// Package fujitone is the narrow bridge that Fujitone's Android app calls
// through gomobile. It wraps amcore-hiro-go so that no amcore type crosses the
// language boundary.
//
// Phase 0 scope: sign-in with Apple ID + two-step verification, catalog
// browse/search, stream resolution and a raw PCM reader. Everything here is
// expected to grow; keep the exported surface small and typed.
package fujitone

import (
	"context"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/SyngUp/amcore-hiro-go"
	"github.com/SyngUp/amcore-hiro-go/amsdk"
	"github.com/SyngUp/amcore-hiro-go/playback"
)

// Error codes returned in Error.Code. Kotlin maps these to user-facing text.
const (
	CodeUnknown         = "unknown"
	CodeCredentials     = "credentials"      // e-mail/phone or password unusable
	CodeAuthFailed      = "auth_failed"      // wrong password / Apple refused
	CodeTwoFactorReject = "twofactor_reject" // verification code refused
	CodeLoginNotFound   = "login_not_found"  // no pending 2FA for this login id
	CodeLoginPending    = "login_pending"    // a sign-in is already pending for this account
	CodeLoginBusy       = "login_busy"       // this sign-in is already running
	CodeAccountLimit    = "account_limit"
	CodeAccounts        = "accounts" // sign-out needs an explicit account id
	CodeNoAccount       = "no_account"
	CodeSessionExpired  = "session_expired"
	CodeDeviceLimit     = "device_limit"
	CodePinLimit        = "pin_limit"
	CodeNoSubscription  = "no_subscription"
	CodeUnavailable     = "unavailable" // storefront/region has no such item
	CodeSongID          = "song_id"
	CodeSong            = "song"
	CodeClosed          = "closed"
	CodePlayback        = "playback"
	CodeQuality         = "quality" // requested quality/policy could not be satisfied
	CodeInterrupted     = "interrupted"
	CodeTimeout         = "timeout"
)

// Error is the only error type crossing the bridge.
type Error struct {
	Code    string
	Message string
	Detail  string
}

func (e *Error) Error() string {
	if e.Detail != "" {
		return e.Code + ": " + e.Message + " (" + e.Detail + ")"
	}
	return e.Code + ": " + e.Message
}

func wrapErr(err error) *Error {
	if err == nil {
		return nil
	}
	var fe *Error
	if errors.As(err, &fe) {
		return fe
	}
	msg := "Something went wrong."
	switch {
	case errors.Is(err, amcore.ErrCredentialsUnusable):
		msg = "Enter a valid Apple Account and password."
	case errors.Is(err, amcore.ErrAuthenticationFailed), errors.Is(err, amcore.ErrUnauthorized):
		msg = "Your Apple Account or password was incorrect."
	case errors.Is(err, amcore.ErrTwoFactorCodeRejected), errors.Is(err, amcore.ErrInvalidTwoStepCode):
		msg = "The verification code was incorrect. Try again."
	case errors.Is(err, amcore.ErrLoginSessionNotFound), errors.Is(err, amcore.ErrLoginPending):
		msg = "This sign-in expired. Start over."
	case errors.Is(err, amcore.ErrLoginSessionBusy):
		msg = "This sign-in is already in progress."
	case errors.Is(err, amcore.ErrAccountLimit):
		msg = "Too many accounts are signed in on this device."
	case errors.Is(err, amcore.ErrNoAccount), errors.Is(err, amcore.ErrAccountNotFound):
		msg = "No Apple Account is signed in."
	case errors.Is(err, amcore.ErrSessionExpired), errors.Is(err, amcore.ErrReauthRequired), errors.Is(err, amsdk.ErrStaleAccount):
		msg = "Your session expired. Sign in again."
	case errors.Is(err, amcore.ErrDeviceLimitReached):
		msg = "This Apple Account has reached its device limit."
	case errors.Is(err, amcore.ErrSubscriptionInactive):
		msg = "This Apple Account does not have an active Apple Music subscription."
	case errors.Is(err, amcore.ErrRegionalUnavailable):
		msg = "This item is not available in your storefront."
	case errors.Is(err, os.ErrClosed), errors.Is(err, amsdk.ErrClosed):
		msg = "The player was closed."
	case errors.Is(err, amsdk.ErrSongID):
		msg = "This song cannot be played."
	case errors.Is(err, playback.ErrQualityUnavailable), errQualityCode(err):
		msg = "This song is not available in the requested quality."
	case errors.Is(err, context.DeadlineExceeded), errors.Is(err, context.Canceled):
		msg = "The request timed out. Check your connection and try again."
	}
	code := CodeUnknown
	switch {
	case errors.Is(err, amcore.ErrCredentialsUnusable):
		code = CodeCredentials
	case errors.Is(err, amcore.ErrAuthenticationFailed), errors.Is(err, amcore.ErrUnauthorized):
		code = CodeAuthFailed
	case errors.Is(err, amcore.ErrTwoFactorCodeRejected), errors.Is(err, amcore.ErrInvalidTwoStepCode):
		code = CodeTwoFactorReject
	case errors.Is(err, amcore.ErrLoginSessionBusy):
		code = CodeLoginBusy
	case errors.Is(err, amcore.ErrLoginPending):
		code = CodeLoginPending
	case errors.Is(err, amcore.ErrLoginSessionNotFound):
		code = CodeLoginNotFound
	case errors.Is(err, amcore.ErrAccountLimit):
		code = CodeAccountLimit
	case errors.Is(err, amcore.ErrNoAccount), errors.Is(err, amcore.ErrAccountNotFound):
		code = CodeNoAccount
	case errors.Is(err, amcore.ErrSessionExpired), errors.Is(err, amcore.ErrReauthRequired), errors.Is(err, amsdk.ErrStaleAccount):
		code = CodeSessionExpired
	case errors.Is(err, amcore.ErrDeviceLimitReached):
		code = CodeDeviceLimit
	case errors.Is(err, amcore.ErrSubscriptionInactive):
		code = CodeNoSubscription
	case errors.Is(err, amcore.ErrRegionalUnavailable):
		code = CodeUnavailable
	case errors.Is(err, amsdk.ErrSongID):
		code = CodeSongID
	case errors.Is(err, playback.ErrQualityUnavailable), errQualityCode(err):
		code = CodeQuality
	case errors.Is(err, os.ErrClosed), errors.Is(err, amsdk.ErrClosed):
		code = CodeClosed
	case errors.Is(err, context.DeadlineExceeded), errors.Is(err, context.Canceled):
		code = CodeTimeout
	}
	detail := err.Error()
	// Never leak long internals to the UI; the detail is for logs only.
	if len(detail) > 300 {
		detail = detail[:300] + "…"
	}
	return &Error{Code: code, Message: msg, Detail: detail}
}

// Result is a tiny envelope so Kotlin can read structured errors without
// exceptions crossing gomobile. Data is a JSON document.
type Result struct {
	OK    bool
	Data  string // JSON
	Error *Error
}

func ok(data any) *Result {
	if data == nil {
		data = struct{}{}
	}
	b, err := json.Marshal(data)
	if err != nil {
		return &Result{OK: false, Error: &Error{Code: CodeUnknown, Message: "Could not encode the response.", Detail: err.Error()}}
	}
	return &Result{OK: true, Data: string(b)}
}

func fail(err error) *Result {
	return &Result{OK: false, Error: wrapErr(err)}
}

// Core owns the amcore manager, SDK client and caches. One instance per
// process. All methods are safe for concurrent use.
type Core struct {
	mu       sync.Mutex
	stateDir string
	rootDir  string
	mgr      *amcore.Manager
	sdk      *amsdk.Client
	closed   bool
	starts   sync.WaitGroup // in-flight asynchronous device provisioning
	pcm      map[int]*pcmHandle
	nextPcm  int
	// sessions are the playback sessions whose amhelper listens on a real
	// loopback TCP port, keyed by account id. The SDK's own client keeps its
	// helpers in-process (host amhelper.internal), which only Go's HTTP client
	// can reach; the Android player fetches streams over HTTP itself.
	sessions map[string]*amsdk.Session
	hints    *playback.HintStore
	// bridge serves the decoded, seekable form of finite Apple Music songs to
	// the phone's player; see streambridge.go.
	bridge *streamBridge
	// pages caches shaped catalogue pages so going back to a page does not
	// refetch it; see pagecache.go.
	pages *pageCache

	// profileMu guards the cached Apple Music profile and subscription
	// fields of each account; see profile.go.
	profileMu sync.Mutex
	profiles  map[string]*profileEntry

	// langMu guards the per-storefront catalogue language tags; see lang.go.
	langMu    sync.Mutex
	langCache map[string]string

	// hiddenMu guards the per-account recent-track dismissals; see history.go.
	hiddenMu sync.Mutex
	hidden   map[string]map[string]bool

	// videoMu guards the in-flight music-video downloads and the loopback
	// serving table; see video.go.
	videoMu sync.Mutex
	videos  map[string]*videoJob

	// actMu guards the opt-in play-activity reporters; see activity.go.
	actMu    sync.Mutex
	activity map[string]*activitySession

	// pcmCache is the scoped disk cache for streams the PCM engine plays;
	// see pcmcache.go.
	pcmCache *pcmCache

	// prefetchMu guards the cancellable prefetch in flight, if any.
	prefetchMu     sync.Mutex
	prefetchSeq    uint64
	prefetchCancel context.CancelFunc
}

// New creates the directory layout the SDK expects under stateDir. The paths
// are supplied by Android (app-private, no-backup storage).
func New(stateDir string) (*Core, error) {
	root := filepath.Clean(strings.TrimSpace(stateDir))
	if root == "" || root == "." {
		return nil, &Error{Code: CodeUnknown, Message: "Storage directory is missing."}
	}
	for _, dir := range []string{filepath.Join(root, "accounts"), filepath.Join(root, "cache")} {
		if err := os.MkdirAll(dir, 0o700); err != nil {
			return nil, &Error{Code: CodeUnknown, Message: "Could not prepare app storage.", Detail: err.Error()}
		}
	}
	// The playback resolver persists negative "no rendition" answers for seven
	// days. Builds before catalog hints reached the playback session could
	// record a lossless song as having no ALAC or audio because the helper was
	// asked without the catalog's enhancedHls master URL. Drop that state once
	// so those stale misses do not keep forcing AAC after the hint fix.
	playbackCache := filepath.Join(root, "cache", "playback")
	if err := os.MkdirAll(playbackCache, 0o700); err == nil {
		marker := filepath.Join(playbackCache, "catalog-hints-v1")
		if _, statErr := os.Stat(marker); errors.Is(statErr, os.ErrNotExist) {
			_ = os.Remove(filepath.Join(playbackCache, "playback.json"))
			_ = os.WriteFile(marker, []byte("1"), 0o600)
		}
	}
	return &Core{
		stateDir: filepath.Join(root, "accounts"),
		rootDir:  root,
		pages:    newPageCache(64, 5*time.Minute),
		pcmCache: newPcmCache(filepath.Join(root, "cache", "pcm"), pcmCacheLimitDefault),
	}, nil
}

func (c *Core) ensureOpenLocked() error {
	if c.closed {
		return &Error{Code: CodeClosed, Message: "The player was closed."}
	}
	if c.mgr != nil {
		return nil
	}
	mgr, err := amcore.Open(c.stateDir, amcore.ManagerOptions{})
	if err != nil {
		return err
	}
	sdk, err := amsdk.Open(amsdk.Config{
		Manager:  mgr,
		CacheDir: filepath.Join(c.rootDir, "cache"),
	})
	if err != nil {
		_ = mgr.Close()
		return err
	}
	c.mgr, c.sdk = mgr, sdk
	return nil
}

// Close releases the SDK and stops any in-flight provisioning wait.
func (c *Core) Close() {
	c.cancelPrefetch()
	c.mu.Lock()
	if c.closed {
		c.mu.Unlock()
		return
	}
	c.closed = true
	handles := c.closePcmLocked()
	bridge := c.closeStreamBridgeLocked()
	for id, s := range c.sessions {
		_ = s.Close()
		delete(c.sessions, id)
	}
	c.cancelAllActivity()
	c.cancelAllVideos()
	if c.sdk != nil {
		_ = c.sdk.Close()
	}
	if c.mgr != nil {
		_ = c.mgr.Close()
	}
	c.mu.Unlock()
	for _, h := range handles {
		h.release()
	}
	bridge.Close()
	c.starts.Wait()
}

type accountInfo struct {
	ID                 string `json:"id"`
	Name               string `json:"name"`
	DisplayName        string `json:"displayName,omitempty"`
	AvatarURL          string `json:"avatarUrl,omitempty"`
	Region             string `json:"region"`
	Ready              bool   `json:"ready"`
	Default            bool   `json:"default"`
	SubscriptionActive *bool  `json:"subscriptionActive,omitempty"`
	SubscriptionState  string `json:"subscriptionState,omitempty"`
}

func toAccountInfo(in amcore.AccountInfo) accountInfo {
	return accountInfo{ID: in.ID, Name: in.Name, Region: in.Region, Ready: in.Ready, Default: in.Default}
}

type loginReply struct {
	Status  string       `json:"status"` // "logged_in" | "needs_2fa"
	LoginID string       `json:"loginId"`
	Account *accountInfo `json:"account,omitempty"`
}

// Accounts returns the accounts loaded from the state directory, each with
// the Apple Music profile name, avatar and subscription it has when known.
// Profile lookups run together so a list of accounts costs one round trip.
func (c *Core) Accounts() *Result {
	mgr, err := c.manager()
	if err != nil {
		return fail(err)
	}
	accs := mgr.Accounts()
	out := make([]accountInfo, len(accs))
	ctx, cancel := context.WithTimeout(context.Background(), accountProfileTimeout)
	defer cancel()
	var wg sync.WaitGroup
	for i, a := range accs {
		out[i] = toAccountInfo(a)
		wg.Add(1)
		go func(i int, a amcore.AccountInfo) {
			defer wg.Done()
			applyAccountProfile(&out[i], c.accountProfileFor(ctx, mgr, a.ID, a.ID))
		}(i, a)
	}
	wg.Wait()
	return ok(out)
}

// SignedIn reports whether at least one ready account exists. This is the
// session gate's only source of truth.
func (c *Core) SignedIn() bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureOpenLocked(); err != nil {
		return false
	}
	for _, a := range c.mgr.Accounts() {
		if a.Ready {
			return true
		}
	}
	return false
}

// StartLogin begins an Apple ID sign-in. It returns status "needs_2fa" with a
// LoginID when Apple requires a verification code, or "logged_in" with the
// account when it does not. Provisioning a new device can be slow, so callers
// should run it off the main thread.
func (c *Core) StartLogin(username, password string) *Result {
	c.mu.Lock()
	if c.closed {
		c.mu.Unlock()
		return fail(&Error{Code: CodeClosed, Message: "The player was closed."})
	}
	if err := c.ensureOpenLocked(); err != nil {
		c.mu.Unlock()
		return fail(err)
	}
	// The manager's login may block on device provisioning. Leave the lock
	// held only for lifecycle bookkeeping; amcore serialises logins itself.
	c.mu.Unlock()

	res, err := c.mgr.StartLogin(context.Background(), username, password)
	if err != nil {
		return fail(err)
	}
	reply := loginReply{Status: res.Status, LoginID: res.LoginID}
	if res.Account != nil {
		ai := toAccountInfo(*res.Account)
		reply.Account = &ai
	}
	return ok(reply)
}

// SubmitTwoFactor completes a pending sign-in with the six-digit code.
func (c *Core) SubmitTwoFactor(loginID, code string) *Result {
	c.mu.Lock()
	if c.closed {
		c.mu.Unlock()
		return fail(&Error{Code: CodeClosed, Message: "The player was closed."})
	}
	if c.mgr == nil {
		c.mu.Unlock()
		return fail(&Error{Code: CodeLoginNotFound, Message: "This sign-in expired. Start over."})
	}
	c.mu.Unlock()

	res, err := c.mgr.SubmitTwoFactor(context.Background(), loginID, code)
	if err != nil {
		return fail(err)
	}
	reply := loginReply{Status: res.Status, LoginID: res.LoginID}
	if res.Account != nil {
		ai := toAccountInfo(*res.Account)
		reply.Account = &ai
	}
	return ok(reply)
}

// CancelLogin abandons a pending sign-in.
func (c *Core) CancelLogin(loginID string) bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.mgr == nil {
		return false
	}
	return c.mgr.CancelLogin(loginID)
}

// SignOut removes an account and its session from the device. It refuses to
// act when accountID is empty unless force is true.
func (c *Core) SignOut(accountID string, force bool) *Result {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureOpenLocked(); err != nil {
		return fail(err)
	}
	id := strings.TrimSpace(accountID)
	if id == "" {
		accs := c.mgr.Accounts()
		if len(accs) == 0 {
			return ok(nil) // nothing is signed in: signing out is a no-op
		}
		if len(accs) != 1 && !force {
			return fail(&Error{Code: CodeAccounts, Message: "Choose which Apple Account to sign out."})
		}
		id = accs[0].ID
	}
	if err := c.mgr.RemoveAccount(id); err != nil {
		return fail(err)
	}
	c.forgetAccountProfile(id)
	c.cancelActivityFor(id)
	// The removed account's playback session (and loopback helper) is no
	// longer usable; drop every session so the next resolve reopens only the
	// accounts that are still signed in.
	for sid, s := range c.sessions {
		_ = s.Close()
		delete(c.sessions, sid)
	}
	return ok(nil)
}

// SetDefaultAccount selects the account used by catalog and stream calls.
func (c *Core) SetDefaultAccount(accountID string) *Result {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureOpenLocked(); err != nil {
		return fail(err)
	}
	if err := c.mgr.SetDefault(accountID); err != nil {
		return fail(err)
	}
	return ok(nil)
}

// client returns the shared SDK client once the core is opened. The caller
// must not hold c.mu across network calls; the client is safe for concurrent
// use and reports ErrClosed on its own after Close.
func (c *Core) client() (*amsdk.Client, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureOpenLocked(); err != nil {
		return nil, err
	}
	return c.sdk, nil
}

// manager returns the open account manager. Like client, it only guards the
// lazy open with c.mu; the manager is safe for concurrent use and callers must
// not hold c.mu across the network calls made through it.
func (c *Core) manager() (*amcore.Manager, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureOpenLocked(); err != nil {
		return nil, err
	}
	return c.mgr, nil
}

// accountCtx scopes an SDK call to one account without touching the manager's
// default selection. An empty accountID uses the default account.
func accountCtx(accountID string) context.Context {
	ctx := context.Background()
	if a := strings.TrimSpace(accountID); a != "" {
		ctx = amcore.WithAccount(ctx, a)
	}
	return ctx
}
