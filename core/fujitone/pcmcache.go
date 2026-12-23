package fujitone

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	amcore "github.com/SyngUp/amcore-hiro-go"
	"github.com/SyngUp/amcore-hiro-go/amhelper"
	"github.com/SyngUp/amcore-hiro-go/playback"
	"github.com/SyngUp/amcore-hiro-go/player"
)

// pcmCache keeps the encoded Apple streams the PCM engine plays on disk.
//
// The key covers everything that changes which bytes Apple sends: the account,
// the storefront, the exact quality ask, the Atmos/render hint and the policy
// limits that shaped the ask, plus the track id. A lossless ask can therefore
// never be served a bitrate-capped rendition cached under a data-saver policy,
// and one account's or country's files never answer another's.
//
// Every kept entry is a complete audio file (.audio) plus a small JSON sidecar
// (.json) recording the stream facts and the file's SHA-256. A lookup checks
// the size and hash before handing the file to a decoder; a damaged entry is
// removed and treated as a miss so the track is fetched again. Least-recently
// used entries are evicted past the configured byte limit, which is the same
// budget the Settings cache-size control owns.
type pcmCache struct {
	dir string

	mu     sync.Mutex
	limit  int64
	memMu  sync.Mutex
	verify map[string]verifiedFile
}

type verifiedFile struct {
	size    int64
	modTime int64
}

// pcmCacheLimitDefault mirrors AppSettings.DEFAULT_CACHE_LIMIT_BYTES (512 MiB)
// until the app configures its own value over the bridge.
const pcmCacheLimitDefault = 512 << 20

const (
	pcmCacheVersion  = 1
	pcmCacheAudioExt = ".audio"
	pcmCacheMetaExt  = ".json"
)

type pcmCacheScope struct {
	AccountID  string
	Storefront string
	Quality    string
	Render     string
	Policy     string
	TrackID    string
}

func policyScopeKey(p playback.QualityPolicy, render pcmRender) string {
	return fmt.Sprintf("%s|%d|%d|%d|%s", p.Mode, p.MaxSampleRate, p.MaxBitDepth, p.MaxBitRate, render)
}

func (s pcmCacheScope) key() string {
	h := sha256.New()
	for _, field := range []string{
		"v1",
		strings.ToLower(strings.TrimSpace(s.AccountID)),
		strings.ToUpper(strings.TrimSpace(s.Storefront)),
		strings.ToLower(strings.TrimSpace(s.Quality)),
		strings.TrimSpace(s.Render),
		s.Policy,
		strings.TrimSpace(s.TrackID),
	} {
		fmt.Fprintf(h, "%d:%s\x00", len(field), field)
	}
	return hex.EncodeToString(h.Sum(nil))
}

// pcmCacheMeta is the sidecar of one cached stream. It deliberately never
// carries the signed URL or request headers: those expire and are not needed
// to play cached bytes.
type pcmCacheMeta struct {
	Version  int    `json:"version"`
	Key      string `json:"key"`
	TrackID  string `json:"trackId"`
	Account  string `json:"accountId,omitempty"`
	Region   string `json:"storefront,omitempty"`
	QualityQ string `json:"qualityAsk,omitempty"`
	Render   string `json:"render,omitempty"`
	Policy   string `json:"policy,omitempty"`

	Size     int64  `json:"size"`
	SHA256   string `json:"sha256"`
	CachedAt int64  `json:"cachedAt,omitempty"`

	Quality          string             `json:"quality,omitempty"`
	RequestedQuality string             `json:"requestedQuality,omitempty"`
	FallbackReason   string             `json:"fallbackReason,omitempty"`
	Type             string             `json:"type,omitempty"`
	Codec            string             `json:"codec,omitempty"`
	SampleRate       int                `json:"sampleRate,omitempty"`
	BitDepth         int                `json:"bitDepth,omitempty"`
	BitRate          int                `json:"bitRate,omitempty"`
	Atmos            bool               `json:"atmos,omitempty"`
	NoAtmos          bool               `json:"noAtmos,omitempty"`
	DurationMs       int64              `json:"durationMs,omitempty"`
	Loudness         *amhelper.Loudness `json:"loudness,omitempty"`
}

func newPcmCacheMeta(scope pcmCacheScope, st *playback.Stream, render pcmRender) pcmCacheMeta {
	meta := pcmCacheMeta{
		Version:    pcmCacheVersion,
		TrackID:    scope.TrackID,
		Account:    scope.AccountID,
		Region:     scope.Storefront,
		QualityQ:   scope.Quality,
		Render:     scope.Render,
		Policy:     scope.Policy,
		Quality:    st.Quality,
		Type:       st.Type,
		Codec:      st.Codec,
		SampleRate: st.SampleRate,
		BitDepth:   st.BitDepth,
		BitRate:    st.BitRate,
		Atmos:      st.Atmos,
		NoAtmos:    st.NoAtmos,
		Loudness:   st.Loudness,
	}
	meta.RequestedQuality = st.RequestedQuality
	meta.FallbackReason = string(st.FallbackReason)
	meta.DurationMs = st.Duration.Milliseconds()
	return meta
}

// stream reconstructs the stream facts a cached entry needs for its pcmInfo
// and decoder setup. The network-only fields stay empty.
func (m *pcmCacheMeta) stream() *playback.Stream {
	st := &playback.Stream{
		RequestedQuality: m.RequestedQuality,
		FallbackReason:   playback.FallbackReason(m.FallbackReason),
		Type:             m.Type,
		Duration:         time.Duration(m.DurationMs) * time.Millisecond,
		Codec:            m.Codec,
		SampleRate:       m.SampleRate,
		BitDepth:         m.BitDepth,
		BitRate:          m.BitRate,
		Atmos:            m.Atmos,
		NoAtmos:          m.NoAtmos,
		Quality:          m.Quality,
		Size:             m.Size,
		Loudness:         m.Loudness,
	}
	return st
}

func newPcmCache(dir string, limit int64) *pcmCache {
	if limit < 0 {
		limit = 0
	}
	_ = os.MkdirAll(dir, 0o700)
	return &pcmCache{
		dir:    dir,
		limit:  limit,
		verify: make(map[string]verifiedFile),
	}
}

func pcmCacheKeepable(typ, codec string) bool {
	return strings.TrimSpace(typ) != "" || strings.TrimSpace(codec) != ""
}

func hashFile(f *os.File) (string, error) {
	if _, err := f.Seek(0, io.SeekStart); err != nil {
		return "", err
	}
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return "", err
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

// open verifies and opens the complete entry for key. Damaged entries are
// removed and reported as misses. The returned file is positioned at 0 and
// owned by the caller.
func (c *pcmCache) open(key string) (*os.File, *pcmCacheMeta, bool) {
	if c == nil || key == "" {
		return nil, nil, false
	}
	metaPath := filepath.Join(c.dir, key+pcmCacheMetaExt)
	audioPath := filepath.Join(c.dir, key+pcmCacheAudioExt)
	raw, err := os.ReadFile(metaPath)
	if err != nil {
		return nil, nil, false
	}
	var meta pcmCacheMeta
	if err := json.Unmarshal(raw, &meta); err != nil ||
		meta.Version != pcmCacheVersion ||
		meta.Key != key ||
		meta.Size <= 0 ||
		meta.SHA256 == "" ||
		!pcmCacheKeepable(meta.Type, meta.Codec) {
		c.removeEntry(key)
		return nil, nil, false
	}
	f, err := os.Open(audioPath)
	if err != nil {
		c.removeEntry(key)
		return nil, nil, false
	}
	info, err := f.Stat()
	if err != nil || !info.Mode().IsRegular() || info.Size() != meta.Size {
		f.Close()
		c.removeEntry(key)
		return nil, nil, false
	}
	if !c.verifyFile(key, f, info) {
		f.Close()
		c.removeEntry(key)
		return nil, nil, false
	}
	if _, err := f.Seek(0, io.SeekStart); err != nil {
		f.Close()
		return nil, nil, false
	}
	now := time.Now()
	if err := os.Chtimes(audioPath, now, now); err == nil {
		if touched, statErr := f.Stat(); statErr == nil {
			c.rememberVerified(key, touched)
		}
	}
	return f, &meta, true
}

func (c *pcmCache) verifyFile(key string, f *os.File, info os.FileInfo) bool {
	stamp := verifiedFile{size: info.Size(), modTime: info.ModTime().UnixNano()}
	c.memMu.Lock()
	ok := c.verify[key] == stamp
	c.memMu.Unlock()
	if ok {
		return true
	}
	sum, err := hashFile(f)
	if err != nil {
		return false
	}
	raw, err := os.ReadFile(filepath.Join(c.dir, key+pcmCacheMetaExt))
	if err != nil {
		return false
	}
	var meta pcmCacheMeta
	if err := json.Unmarshal(raw, &meta); err != nil {
		return false
	}
	if !strings.EqualFold(meta.SHA256, sum) {
		return false
	}
	c.rememberVerified(key, info)
	return true
}

func (c *pcmCache) rememberVerified(key string, info os.FileInfo) {
	c.memMu.Lock()
	c.verify[key] = verifiedFile{size: info.Size(), modTime: info.ModTime().UnixNano()}
	c.memMu.Unlock()
}

func (c *pcmCache) forgetVerified(key string) {
	c.memMu.Lock()
	delete(c.verify, key)
	c.memMu.Unlock()
}

func (c *pcmCache) removeEntry(key string) {
	_ = os.Remove(filepath.Join(c.dir, key+pcmCacheAudioExt))
	_ = os.Remove(filepath.Join(c.dir, key+pcmCacheMetaExt))
	c.forgetVerified(key)
}

func (c *pcmCache) entryPath(key string) string {
	return filepath.Join(c.dir, key+pcmCacheAudioExt)
}

func (c *pcmCache) limitBytes() int64 {
	if c == nil {
		return 0
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.limit
}

// canKeep reports whether a file of size bytes fits the cache budget. An
// unknown size (<= 0) is allowed to start and checked again once complete.
func (c *pcmCache) canKeep(size int64) bool {
	if c == nil {
		return false
	}
	limit := c.limitBytes()
	if limit <= 0 {
		return false
	}
	return size <= 0 || size <= limit/4
}

// beginPart creates the temp file a player download writes into, or nil when
// the cache would not keep a track this large.
func (c *pcmCache) beginPart(size int64) *os.File {
	if !c.canKeep(size) {
		return nil
	}
	if err := os.MkdirAll(c.dir, 0o700); err != nil {
		return nil
	}
	f, err := os.CreateTemp(c.dir, "pcm-*.part")
	if err != nil {
		return nil
	}
	return f
}

// keeper returns the keep callback handed to a transfer. It hashes the
// completed part, renames it into place, writes the sidecar and prunes.
func (c *pcmCache) keeper(key string, meta pcmCacheMeta) func(part string, n int64) (string, bool) {
	return func(part string, n int64) (string, bool) {
		return c.keep(key, meta, part, n)
	}
}

func (c *pcmCache) keep(key string, meta pcmCacheMeta, part string, n int64) (string, bool) {
	if c == nil || key == "" || part == "" {
		return part, false
	}
	info, err := os.Stat(part)
	if err != nil || !info.Mode().IsRegular() || info.Size() <= 0 {
		return part, false
	}
	size := info.Size()
	if n > 0 && n != size {
		return part, false
	}
	if !pcmCacheKeepable(meta.Type, meta.Codec) {
		return part, false
	}
	limit := c.limitBytes()
	if limit <= 0 || size > limit/4 {
		return part, false
	}
	f, err := os.Open(part)
	if err != nil {
		return part, false
	}
	sum, herr := hashFile(f)
	f.Close()
	if herr != nil || sum == "" {
		return part, false
	}
	meta.Version = pcmCacheVersion
	meta.Key = key
	meta.Size = size
	meta.SHA256 = sum
	meta.CachedAt = time.Now().UnixMilli()
	raw, err := json.Marshal(meta)
	if err != nil {
		return part, false
	}

	c.mu.Lock()
	defer c.mu.Unlock()
	if c.limit <= 0 || size > c.limit/4 {
		return part, false
	}
	if err := os.MkdirAll(c.dir, 0o700); err != nil {
		return part, false
	}
	audioPath := c.entryPath(key)
	metaPath := filepath.Join(c.dir, key+pcmCacheMetaExt)
	if err := os.Rename(part, audioPath); err != nil {
		// A stale entry may be open or otherwise in the way; replace it.
		_ = os.Remove(audioPath)
		if retry := os.Rename(part, audioPath); retry != nil {
			return part, false
		}
	}
	if err := writeAtomic(metaPath, raw); err != nil {
		_ = os.Remove(audioPath)
		c.forgetVerified(key)
		return part, false
	}
	if st, err := os.Stat(audioPath); err == nil {
		c.rememberVerified(key, st)
	}
	c.pruneLocked(audioPath)
	return audioPath, true
}

func writeAtomic(path string, data []byte) error {
	dir := filepath.Dir(path)
	tmp, err := os.CreateTemp(dir, ".meta-*.part")
	if err != nil {
		return err
	}
	tmpPath := tmp.Name()
	if _, err := tmp.Write(data); err != nil {
		tmp.Close()
		_ = os.Remove(tmpPath)
		return err
	}
	if err := tmp.Close(); err != nil {
		_ = os.Remove(tmpPath)
		return err
	}
	if err := os.Rename(tmpPath, path); err != nil {
		_ = os.Remove(path)
		if retry := os.Rename(tmpPath, path); retry != nil {
			_ = os.Remove(tmpPath)
			return retry
		}
	}
	return nil
}

type pcmCacheEntry struct {
	key     string
	audio   string
	meta    string
	size    int64
	modTime int64
}

// scanLocked lists the complete-looking entries and removes orphans and
// damaged sidecars. Caller holds c.mu.
func (c *pcmCache) scanLocked(removeBad bool) []pcmCacheEntry {
	dirEntries, err := os.ReadDir(c.dir)
	if err != nil {
		return nil
	}
	audio := make(map[string]bool)
	metaFiles := make(map[string]bool)
	for _, e := range dirEntries {
		if e.IsDir() {
			continue
		}
		name := e.Name()
		switch {
		case strings.HasSuffix(name, pcmCacheAudioExt):
			audio[strings.TrimSuffix(name, pcmCacheAudioExt)] = true
		case strings.HasSuffix(name, pcmCacheMetaExt):
			metaFiles[strings.TrimSuffix(name, pcmCacheMetaExt)] = true
		}
	}
	var out []pcmCacheEntry
	for key := range metaFiles {
		metaPath := filepath.Join(c.dir, key+pcmCacheMetaExt)
		audioPath := c.entryPath(key)
		raw, err := os.ReadFile(metaPath)
		bad := err != nil
		var meta pcmCacheMeta
		if !bad {
			if json.Unmarshal(raw, &meta) != nil || meta.Version != pcmCacheVersion ||
				meta.Key != key || meta.Size <= 0 || meta.SHA256 == "" ||
				!pcmCacheKeepable(meta.Type, meta.Codec) {
				bad = true
			}
		}
		var st os.FileInfo
		if !bad {
			st, err = os.Stat(audioPath)
			if err != nil || !st.Mode().IsRegular() || st.Size() != meta.Size {
				bad = true
			}
		}
		if bad {
			if removeBad {
				_ = os.Remove(audioPath)
				_ = os.Remove(metaPath)
				c.forgetVerified(key)
			}
			continue
		}
		out = append(out, pcmCacheEntry{
			key:     key,
			audio:   audioPath,
			meta:    metaPath,
			size:    st.Size(),
			modTime: st.ModTime().UnixNano(),
		})
		delete(audio, key)
	}
	if removeBad {
		for key := range audio {
			// Audio without a usable sidecar can never be served.
			_ = os.Remove(c.entryPath(key))
			c.forgetVerified(key)
		}
		c.dropStalePartsLocked()
	}
	return out
}

func (c *pcmCache) dropStalePartsLocked() {
	parts, _ := filepath.Glob(filepath.Join(c.dir, "pcm-*.part"))
	now := time.Now()
	for _, path := range parts {
		if info, err := os.Stat(path); err == nil && now.Sub(info.ModTime()) > time.Hour {
			_ = os.Remove(path)
		}
	}
	metas, _ := filepath.Glob(filepath.Join(c.dir, ".meta-*.part"))
	for _, path := range metas {
		if info, err := os.Stat(path); err == nil && now.Sub(info.ModTime()) > time.Hour {
			_ = os.Remove(path)
		}
	}
}

// pruneLocked drops least-recently-used entries until the rest fit the limit.
// keepPath is never dropped. Caller holds c.mu.
func (c *pcmCache) pruneLocked(keepPath string) {
	c.dropStalePartsLocked()
	entries := c.scanLocked(true)
	sort.Slice(entries, func(i, j int) bool {
		if entries[i].modTime != entries[j].modTime {
			return entries[i].modTime < entries[j].modTime
		}
		return entries[i].key < entries[j].key
	})
	var total int64
	for _, e := range entries {
		total += e.size
	}
	for _, e := range entries {
		if total <= c.limit {
			return
		}
		if e.audio == keepPath {
			continue
		}
		if err := os.Remove(e.audio); err == nil || errors.Is(err, os.ErrNotExist) {
			total -= e.size
			_ = os.Remove(e.meta)
			c.forgetVerified(e.key)
		}
	}
}

func (c *pcmCache) setLimit(limit int64) {
	if c == nil {
		return
	}
	if limit < 0 {
		limit = 0
	}
	c.mu.Lock()
	c.limit = limit
	c.pruneLocked("")
	c.mu.Unlock()
}

func (c *pcmCache) clear() {
	if c == nil {
		return
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	entries, err := os.ReadDir(c.dir)
	if err == nil {
		for _, e := range entries {
			name := e.Name()
			if strings.HasSuffix(name, pcmCacheAudioExt) ||
				strings.HasSuffix(name, pcmCacheMetaExt) ||
				strings.HasSuffix(name, ".part") {
				_ = os.Remove(filepath.Join(c.dir, name))
			}
		}
	}
	c.memMu.Lock()
	c.verify = make(map[string]verifiedFile)
	c.memMu.Unlock()
}

func (c *pcmCache) stats() pcmCacheStats {
	if c == nil {
		return pcmCacheStats{}
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	entries := c.scanLocked(true)
	var bytes int64
	for _, e := range entries {
		bytes += e.size
	}
	return pcmCacheStats{
		Entries:    len(entries),
		Bytes:      bytes,
		LimitBytes: c.limit,
	}
}

type pcmCacheStats struct {
	Entries    int   `json:"entries"`
	Bytes      int64 `json:"bytes"`
	LimitBytes int64 `json:"limitBytes"`
}

type pcmPrefetchReply struct {
	Cached bool  `json:"cached"`
	Bytes  int64 `json:"bytes,omitempty"`
}

// PcmCacheConfigure sets the PCM disk cache budget in bytes and evicts past
// it. Long.MAX_VALUE from the app means unlimited; zero keeps nothing.
func (c *Core) PcmCacheConfigure(limitBytes int64) *Result {
	c.pcmCache.setLimit(limitBytes)
	return ok(c.pcmCache.stats())
}

// PcmCacheStats reports the cache's entry count, bytes on disk and budget.
func (c *Core) PcmCacheStats() *Result {
	return ok(c.pcmCache.stats())
}

// PcmCacheClear removes every cached PCM stream.
func (c *Core) PcmCacheClear() *Result {
	c.pcmCache.clear()
	return ok(c.pcmCache.stats())
}

// PcmCancelPrefetch stops the in-flight prefetch, if any. The partial file is
// discarded; a completed entry stays cached.
func (c *Core) PcmCancelPrefetch() *Result {
	c.cancelPrefetch()
	return ok(nil)
}

func (c *Core) cancelPrefetch() {
	c.prefetchMu.Lock()
	c.prefetchSeq++
	cancel := c.prefetchCancel
	c.prefetchCancel = nil
	c.prefetchMu.Unlock()
	if cancel != nil {
		cancel()
	}
}

func (c *Core) beginPrefetch() (context.Context, func()) {
	ctx, cancel := context.WithCancel(context.Background())
	c.prefetchMu.Lock()
	c.prefetchSeq++
	seq := c.prefetchSeq
	prev := c.prefetchCancel
	c.prefetchCancel = cancel
	c.prefetchMu.Unlock()
	if prev != nil {
		prev()
	}
	return ctx, func() {
		c.prefetchMu.Lock()
		if c.prefetchSeq == seq {
			c.prefetchCancel = nil
		}
		c.prefetchMu.Unlock()
		cancel()
	}
}

// PcmPrefetch resolves trackID and downloads the exact stream PcmOpenPolicy
// would play into the PCM disk cache, so the next open is instant and works
// offline. A cache hit or an entry too large for the budget returns without
// downloading. Network call: run it off the main thread.
func (c *Core) PcmPrefetch(accountID, trackID, quality, policyJSON string) *Result {
	id := trimSpace(trackID)
	if id == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
	}
	policy, renderHint, err := parseQualityPolicyWithRender(policyJSON)
	if err != nil {
		return fail(err)
	}
	q := trimSpace(quality)
	acctID, storefront, err := c.accountIdentity(accountID)
	if err != nil {
		return fail(err)
	}
	scope := pcmCacheScope{
		AccountID:  acctID,
		Storefront: storefront,
		Quality:    q,
		Render:     string(renderHint),
		Policy:     policyScopeKey(policy, renderHint),
		TrackID:    id,
	}
	key := scope.key()
	if c.pcmCache == nil {
		return ok(pcmPrefetchReply{})
	}
	if f, meta, hit := c.pcmCache.open(key); hit {
		n := meta.Size
		f.Close()
		return ok(pcmPrefetchReply{Cached: true, Bytes: n})
	}
	cl, err := c.client()
	if err != nil {
		return fail(err)
	}
	session, sid, sregion, err := c.playbackSessionInfo(accountID)
	if err != nil {
		return fail(err)
	}
	scope.AccountID = sid
	scope.Storefront = sregion
	key = scope.key()

	ctx, done := c.beginPrefetch()
	defer done()
	// The session's storefront is authoritative; a file cached under it may
	// exist even when the account summary's region string differed.
	if f, meta, hit := c.pcmCache.open(key); hit {
		n := meta.Size
		f.Close()
		return ok(pcmPrefetchReply{Cached: true, Bytes: n})
	}
	if ctx.Err() != nil {
		return fail(ctx.Err())
	}
	resolveCtx := ctx
	if a := trimSpace(accountID); a != "" {
		resolveCtx = amcore.WithAccount(ctx, a)
	}
	st, err := c.resolvePlaybackPolicy(resolveCtx, accountID, id, q, policy)
	if err != nil {
		return fail(err)
	}
	if st == nil || (trimSpace(st.URL) == "" && st.Open == nil) {
		return fail(&Error{Code: CodePlayback, Message: "Could not resolve this song.", Detail: "empty stream"})
	}
	if !c.pcmCache.canKeep(st.Size) {
		return ok(pcmPrefetchReply{})
	}
	req := streamRequestPolicy(id, q, policy)
	refresh := player.RefreshStream(session, req, st)
	meta := newPcmCacheMeta(scope, st, renderHint)
	keep := c.pcmCache.keeper(key, meta)
	src, err := startPcmSourceKeep(
		ctx,
		c.pcmCache.dir,
		st.URL,
		st.Size,
		st.Headers,
		st.Open,
		cl.HTTPClient(),
		refresh,
		keep,
	)
	if err != nil {
		return fail(err)
	}
	werr := src.wait(ctx)
	src.close()
	if werr != nil {
		return fail(werr)
	}
	if f, m, hit := c.pcmCache.open(key); hit {
		n := m.Size
		f.Close()
		return ok(pcmPrefetchReply{Cached: true, Bytes: n})
	}
	return ok(pcmPrefetchReply{})
}
