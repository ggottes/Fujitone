package fujitone

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/SyngUp/amcore-hiro-go/mp4"
	"github.com/SyngUp/amcore-hiro-go/playback"
)

const (
	// bridgeMaxStreams bounds how many decoded songs the bridge keeps on disk.
	// The least recently used one is dropped first; the next resolve for it
	// simply decodes it again. Entries with a request in flight are never
	// evicted, so the song playing cannot lose its file to a prefetch.
	bridgeMaxStreams = 6
	// bridgeReadyWait bounds how long one HTTP request waits for the track to
	// finish remuxing before answering 503. It stays under the phone's HTTP
	// read timeout so a long lossless track does not look like a dead server;
	// the remux keeps running and the player's retry finds it ready.
	bridgeReadyWait = 20 * time.Second
	// bridgeMaxPrepRetries is how many times a request restarts a failed
	// preparation before falling back to proxying the helper's live stream.
	bridgeMaxPrepRetries = 1
)

// streamBridge is the core's loopback HTTP server for Apple Music songs.
//
// amhelper's own /song/{id}.m4a answers every request with a plain 200 and no
// length: it decrypts and refragments the FairPlay stream as it goes, so it
// cannot say how many bytes will come out or jump to a byte offset. ExoPlayer
// needs both for seeking (a seek is a reopen with `Range: bytes=N-`) and for
// the progress bar, and its MP4 extractor can only seek a file whose moov
// carries sample tables — Apple's fragmented stream has none.
//
// The bridge therefore resolves the song once (the caller's resolve result is
// handed in; a connection never resolves again), decodes the helper's
// decrypted fMP4 into a progressive, faststart M4A in the core's cache
// directory, and serves that file:
//
//   - the file is a normal progressive M4A with moov at the front and sample
//     tables for every sample, so the player knows the duration and can seek
//     to any position;
//   - GET/HEAD carry `Content-Length`, `Accept-Ranges: bytes` and answer
//     `Range: bytes=a-b` (and `a-`, `-n`) with 206 Partial Content plus
//     `Content-Range`; unsatisfiable or malformed ranges get 416. All of that
//     is Go's own http.ServeContent over the spooled file;
//   - when the helper rejects the signed URL (401/403, an expired session
//     token), the bridge re-resolves the track once and finishes the remux
//     with the fresh stream;
//   - if the remux cannot handle an unusual stream, the bridge falls back to
//     proxying the helper's live fMP4 so the song still plays (without seek).
//
// The link is unguessable (a random per-process secret path component and a
// token derived from the session arguments) and bound to loopback. Only
// finite songs go through the bridge; live radio keeps its direct helper URL,
// since there is no length to seek in.
type streamBridge struct {
	dir    string
	secret string
	base   string
	ln     net.Listener
	srv    *http.Server

	// prepare builds the progressive file for one song. Production points it
	// at prepareProgressive; tests replace it to control the spooled bytes.
	prepare bridgePrepare

	mu      sync.Mutex
	streams map[string]*bridgeStream
	order   []string          // tokens, least recently used first
	videos  map[string]string // token -> downloaded music-video MP4 on disk
	closed  bool
}

// bridgePrepare decodes the helper stream described by st into a progressive
// file for token. It returns the file's path. st is only read.
type bridgePrepare func(ctx context.Context, token string, st *playback.Stream) (string, error)

func newStreamBridge(dir string) (*streamBridge, error) {
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return nil, err
	}
	secret, err := bridgeSecret()
	if err != nil {
		return nil, err
	}
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	b := &streamBridge{
		dir:     dir,
		secret:  secret,
		base:    "http://" + ln.Addr().String() + "/" + secret,
		ln:      ln,
		streams: make(map[string]*bridgeStream),
		videos:  make(map[string]string),
	}
	b.prepare = b.prepareProgressive
	mux := http.NewServeMux()
	mux.HandleFunc("GET /"+secret+"/stream/{file}", b.handleStream)
	mux.HandleFunc("HEAD /"+secret+"/stream/{file}", b.handleStream)
	mux.HandleFunc("GET /"+secret+"/video/{file}", b.handleVideo)
	mux.HandleFunc("HEAD /"+secret+"/video/{file}", b.handleVideo)
	b.srv = &http.Server{Handler: mux}
	go func() { _ = b.srv.Serve(ln) }()
	return b, nil
}

func bridgeSecret() (string, error) {
	buf := make([]byte, 16)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return hex.EncodeToString(buf), nil
}

// Close stops the listener, cancels every running remux and removes the
// spooled files.
func (b *streamBridge) Close() {
	if b == nil {
		return
	}
	b.mu.Lock()
	if b.closed {
		b.mu.Unlock()
		return
	}
	b.closed = true
	streams := make([]*bridgeStream, 0, len(b.streams))
	for _, s := range b.streams {
		streams = append(streams, s)
	}
	b.streams = map[string]*bridgeStream{}
	b.order = nil
	b.videos = map[string]string{}
	b.mu.Unlock()
	_ = b.srv.Close()
	for _, s := range streams {
		s.cancelWork()
	}
}

func (b *streamBridge) token(accountID, trackID, quality string) string {
	sum := sha256.Sum256([]byte(b.secret + "\x00" + accountID + "\x00" + trackID + "\x00" + quality))
	return hex.EncodeToString(sum[:16])
}

// serve registers the decoded stream for one resolved song and returns the
// loopback URL that plays it. An entry already built for the same (account,
// track, quality) is reused without decoding again; a failed entry is replaced
// with the stream this call resolved. refresh re-resolves the song when the
// helper rejects the signed URL (it may be nil, which disables the refresh).
// It returns "" when the bridge is closed.
func (b *streamBridge) serve(
	accountID, trackID, quality string,
	st *playback.Stream,
	refresh func(context.Context) (*playback.Stream, error),
) string {
	if st == nil {
		return ""
	}
	token := b.token(accountID, trackID, quality)
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.closed {
		return ""
	}
	s := b.streams[token]
	if s == nil {
		s = newBridgeStream(b, token, accountID, trackID, quality, st, refresh)
		b.streams[token] = s
		s.begin()
	} else if s.hasFailed() {
		s.reset(st, refresh)
	}
	b.touchLocked(token)
	b.evictLocked(token)
	return b.base + "/stream/" + token + ".m4a"
}

func (b *streamBridge) touchLocked(token string) {
	for i, t := range b.order {
		if t == token {
			b.order = append(b.order[:i], b.order[i+1:]...)
			break
		}
	}
	b.order = append(b.order, token)
}

// evictLocked drops the least recently used entries beyond bridgeMaxStreams,
// never the entry just asked for and never one with a request in flight.
func (b *streamBridge) evictLocked(keep string) {
	for len(b.order) > bridgeMaxStreams {
		victim := -1
		for i, t := range b.order {
			if t == keep {
				continue
			}
			s := b.streams[t]
			if s != nil && s.isActive() {
				continue
			}
			victim = i
			break
		}
		if victim < 0 {
			return
		}
		token := b.order[victim]
		b.order = append(b.order[:victim], b.order[victim+1:]...)
		if s := b.streams[token]; s != nil {
			s.cancelWork()
			delete(b.streams, token)
		}
	}
}

func (b *streamBridge) handleStream(w http.ResponseWriter, r *http.Request) {
	token, ok := strings.CutSuffix(r.PathValue("file"), ".m4a")
	if !ok {
		http.NotFound(w, r)
		return
	}
	b.mu.Lock()
	s := b.streams[token]
	if s != nil {
		b.touchLocked(token)
	}
	b.mu.Unlock()
	if s == nil {
		http.NotFound(w, r)
		return
	}
	if !s.enter() {
		http.NotFound(w, r)
		return
	}
	defer s.leave()
	s.serveHTTP(w, r)
}

// bridgeHTTPClient talks to the helper on 127.0.0.1 only: no proxy and no
// transparent decompression of audio bytes.
var bridgeHTTPClient = &http.Client{
	Transport: &http.Transport{
		Proxy:              nil,
		DisableCompression: true,
		MaxIdleConns:       4,
		IdleConnTimeout:    90 * time.Second,
	},
}

// bridgeNoKeys is the KeySource passed for already-decrypted helper output:
// the helper has done FairPlay key delivery, so the progressive muxer must
// never ask for a key. If it ever does, that is a bug worth failing on.
func bridgeNoKeys(int, bool) (mp4.SampleDecrypter, error) {
	return nil, errors.New("stream bridge: input should already be decrypted")
}

// bridgeSourceError is a non-200 answer from the helper (or a refusal while
// opening it). Its status lets the bridge tell an expired signed URL apart
// from a broken stream.
type bridgeSourceError struct {
	status int
}

func (e *bridgeSourceError) Error() string {
	return fmt.Sprintf("stream source answered HTTP %d", e.status)
}

func bridgeAuthFailure(err error) bool {
	var se *bridgeSourceError
	if errors.As(err, &se) {
		return se.status == http.StatusUnauthorized || se.status == http.StatusForbidden
	}
	return false
}

func helperRequest(ctx context.Context, st *playback.Stream) (*http.Request, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, st.URL, nil)
	if err != nil {
		return nil, err
	}
	for k, vs := range st.Headers {
		for _, v := range vs {
			req.Header.Add(k, v)
		}
	}
	return req, nil
}

// prepareProgressive opens the helper's decrypted fMP4 stream for st and
// remuxes it into a progressive faststart M4A in the bridge directory.
func (b *streamBridge) prepareProgressive(ctx context.Context, token string, st *playback.Stream) (string, error) {
	req, err := helperRequest(ctx, st)
	if err != nil {
		return "", err
	}
	resp, err := bridgeHTTPClient.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", &bridgeSourceError{status: resp.StatusCode}
	}

	part := filepath.Join(b.dir, token+".part")
	final := filepath.Join(b.dir, token+".m4a")
	f, err := os.OpenFile(part, os.O_RDWR|os.O_CREATE|os.O_TRUNC, 0o600)
	if err != nil {
		return "", err
	}
	failed := true
	defer func() {
		if failed {
			_ = f.Close()
			_ = os.Remove(part)
		}
	}()
	_, err = mp4.DecryptToProgressiveM4A(ctx, resp.Body, f, bridgeNoKeys, mp4.ProgressiveDecryptOptions{
		DurationSeconds: st.Duration.Seconds(),
		ALACRepair:      mp4.ALACRepairNone,
	})
	if err != nil {
		return "", err
	}
	if err := f.Sync(); err != nil {
		return "", err
	}
	if err := f.Close(); err != nil {
		_ = os.Remove(part)
		return "", err
	}
	if err := os.Rename(part, final); err != nil {
		_ = os.Remove(part)
		return "", err
	}
	failed = false
	return final, nil
}

// bridgeStream is the decode state of one song on the bridge.
type bridgeStream struct {
	bridge    *streamBridge
	token     string
	accountID string
	trackID   string
	quality   string

	mu       sync.Mutex
	st       *playback.Stream
	refresh  func(context.Context) (*playback.Stream, error)
	ready    chan struct{}
	path     string
	err      error
	cancel   context.CancelFunc
	active   int
	closed   bool
	attempts int
}

func newBridgeStream(
	b *streamBridge,
	token, accountID, trackID, quality string,
	st *playback.Stream,
	refresh func(context.Context) (*playback.Stream, error),
) *bridgeStream {
	return &bridgeStream{
		bridge:    b,
		token:     token,
		accountID: accountID,
		trackID:   trackID,
		quality:   quality,
		st:        st,
		refresh:   refresh,
		ready:     make(chan struct{}),
	}
}

// begin starts the background decode; ready closes once the file is built
// (path set) or decoding failed (err set). Called with the bridge lock held,
// before the stream is visible to requests.
func (s *bridgeStream) begin() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.beginLocked()
}

func (s *bridgeStream) beginLocked() {
	ctx, cancel := context.WithCancel(context.Background())
	s.cancel = cancel
	s.path = ""
	s.err = nil
	ready := make(chan struct{})
	s.ready = ready
	go s.run(ctx, ready)
}

// reset replaces a failed (or superseded) preparation with a new one for st.
func (s *bridgeStream) reset(st *playback.Stream, refresh func(context.Context) (*playback.Stream, error)) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		return
	}
	if s.cancel != nil {
		s.cancel()
	}
	if st != nil {
		s.st = st
	}
	if refresh != nil {
		s.refresh = refresh
	}
	s.attempts = 0
	s.beginLocked()
}

func (s *bridgeStream) hasFailed() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.err != nil && !s.closed
}

func (s *bridgeStream) isActive() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.active > 0
}

func (s *bridgeStream) enter() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		return false
	}
	s.active++
	return true
}

func (s *bridgeStream) leave() {
	s.mu.Lock()
	s.active--
	s.mu.Unlock()
}

func (s *bridgeStream) run(ctx context.Context, ready chan struct{}) {
	s.mu.Lock()
	st := s.st
	refresh := s.refresh
	s.mu.Unlock()
	var path string
	var err error
	defer func() {
		if rec := recover(); rec != nil {
			path = ""
			err = fmt.Errorf("stream bridge: panic while decoding: %v", rec)
		}
		if ctx.Err() != nil {
			// Cancelled (evicted or closed) while working: leave nothing behind.
			if path != "" {
				_ = os.Remove(path)
			}
			_ = os.Remove(filepath.Join(s.bridge.dir, s.token+".part"))
		}
		s.mu.Lock()
		s.path, s.err = path, err
		s.mu.Unlock()
		close(ready)
	}()
	if st == nil {
		err = errors.New("stream bridge: no stream to decode")
		return
	}
	path, err = s.bridge.prepare(ctx, s.token, st)
	if err != nil && ctx.Err() == nil && bridgeAuthFailure(err) && refresh != nil {
		fresh, rerr := refresh(ctx)
		if rerr == nil && fresh != nil {
			s.mu.Lock()
			s.st = fresh
			s.mu.Unlock()
			path, err = s.bridge.prepare(ctx, s.token, fresh)
		}
	}
}

// cancelWork stops the background decode and removes any spooled file. Safe
// to call more than once and before the preparation finished.
func (s *bridgeStream) cancelWork() {
	s.mu.Lock()
	s.closed = true
	cancel := s.cancel
	s.mu.Unlock()
	if cancel != nil {
		cancel()
	}
	dir := s.bridge.dir
	for _, p := range []string{filepath.Join(dir, s.token+".m4a"), filepath.Join(dir, s.token+".part")} {
		_ = os.Remove(p)
	}
}

func (s *bridgeStream) serveHTTP(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	deadline := time.NewTimer(bridgeReadyWait)
	defer deadline.Stop()
	for {
		s.mu.Lock()
		ready := s.ready
		s.mu.Unlock()
		select {
		case <-ready:
		case <-ctx.Done():
			return
		case <-deadline.C:
			w.Header().Set("Retry-After", "1")
			http.Error(w, "stream is still preparing", http.StatusServiceUnavailable)
			return
		}

		s.mu.Lock()
		path, err := s.path, s.err
		closed := s.closed
		retry := false
		if err != nil && !closed && s.attempts < bridgeMaxPrepRetries {
			s.attempts++
			s.beginLocked()
			retry = true
		}
		st := s.st
		s.mu.Unlock()
		if closed {
			http.NotFound(w, r)
			return
		}
		if retry {
			continue
		}
		if err != nil || path == "" {
			// The progressive remux is a convenience layer over the helper's
			// live stream. If it could not handle this track, proxy the helper
			// so the song still plays; it simply has no length or seeking.
			s.serveFallback(w, r, st)
			return
		}
		f, oerr := os.Open(path)
		if oerr != nil {
			s.serveFallback(w, r, st)
			return
		}
		info, serr := f.Stat()
		if serr != nil {
			_ = f.Close()
			http.Error(w, "stream unavailable", http.StatusBadGateway)
			return
		}
		w.Header().Set("Content-Type", "audio/mp4")
		w.Header().Set("Accept-Ranges", "bytes")
		http.ServeContent(w, r, s.token+".m4a", info.ModTime(), f)
		_ = f.Close()
		return
	}
}

// serveFallback streams the helper's own fMP4 response through, for a track
// the progressive muxer could not handle. No Content-Length and no Range. An
// expired signed URL is refreshed once before giving up.
func (s *bridgeStream) serveFallback(w http.ResponseWriter, r *http.Request, st *playback.Stream) {
	open := func(stream *playback.Stream) (*http.Response, error) {
		if stream == nil || strings.TrimSpace(stream.URL) == "" {
			return nil, errors.New("stream bridge: no helper URL")
		}
		req, err := helperRequest(r.Context(), stream)
		if err != nil {
			return nil, err
		}
		return bridgeHTTPClient.Do(req)
	}
	resp, err := open(st)
	if err == nil && resp.StatusCode != http.StatusOK &&
		(resp.StatusCode == http.StatusUnauthorized || resp.StatusCode == http.StatusForbidden) {
		_ = resp.Body.Close()
		s.mu.Lock()
		refresh := s.refresh
		s.mu.Unlock()
		if refresh != nil {
			if fresh, rerr := refresh(r.Context()); rerr == nil && fresh != nil {
				s.mu.Lock()
				s.st = fresh
				s.mu.Unlock()
				st = fresh
				resp, err = open(fresh)
			}
		}
	}
	if err != nil {
		http.Error(w, "stream unavailable", http.StatusBadGateway)
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		http.Error(w, "stream unavailable", http.StatusBadGateway)
		return
	}
	w.Header().Set("Content-Type", "audio/mp4")
	w.WriteHeader(http.StatusOK)
	if r.Method == http.MethodHead {
		return
	}
	flusher, _ := w.(http.Flusher)
	buf := make([]byte, 64<<10)
	for {
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			if _, werr := w.Write(buf[:n]); werr != nil {
				return
			}
			if flusher != nil {
				flusher.Flush()
			}
		}
		if rerr != nil {
			return
		}
	}
}

// bridgeEligible reports whether a resolved stream is a finite song the
// range-capable bridge can decode and serve. Live radio is a continuous
// broadcast with no length to seek in, so it keeps its direct helper URL.
func bridgeEligible(trackID string, st *playback.Stream) bool {
	if st == nil {
		return false
	}
	if st.Quality == "live" || strings.HasPrefix(strings.ToLower(strings.TrimSpace(trackID)), "ra.") {
		return false
	}
	return st.Duration > 0 && strings.TrimSpace(st.URL) != ""
}

// streamBridgeURL returns the bridge URL for a resolved finite stream, or ""
// when the bridge cannot serve it (live radio, non-finite streams, shutdown).
func (c *Core) streamBridgeURL(accountID, trackID, quality string, st *playback.Stream) string {
	if !bridgeEligible(trackID, st) {
		return ""
	}
	b, err := c.streamBridge()
	if err != nil {
		return ""
	}
	refresh := func(ctx context.Context) (*playback.Stream, error) {
		return c.resolvePlayback(ctx, accountID, trackID, quality)
	}
	return b.serve(accountID, trackID, quality, st, refresh)
}

func (c *Core) streamBridge() (*streamBridge, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.closed {
		return nil, &Error{Code: CodeClosed, Message: "The player was closed."}
	}
	if c.bridge != nil {
		return c.bridge, nil
	}
	b, err := newStreamBridge(filepath.Join(c.rootDir, "cache", "streambridge"))
	if err != nil {
		return nil, err
	}
	c.bridge = b
	return b, nil
}

// closeStreamBridgeLocked detaches the bridge so Close can stop it outside
// c.mu (its Close cancels workers, which may wait on core calls).
func (c *Core) closeStreamBridgeLocked() *streamBridge {
	b := c.bridge
	c.bridge = nil
	return b
}
