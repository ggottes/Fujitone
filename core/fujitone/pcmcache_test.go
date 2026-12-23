package fujitone

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/SyngUp/amcore-hiro-go/playback"
)

func TestPcmCacheScopeKeySeparatesContexts(t *testing.T) {
	base := pcmCacheScope{
		AccountID:  "acct-1",
		Storefront: "us",
		Quality:    "lossless",
		Render:     "",
		Policy:     policyScopeKey(playback.QualityPolicy{}, pcmRenderDefault),
		TrackID:    "123",
	}
	key := base.key()
	if key == "" || len(key) != 64 {
		t.Fatalf("key = %q, want 64 hex chars", key)
	}
	variants := map[string]pcmCacheScope{
		"account":    func() pcmCacheScope { s := base; s.AccountID = "acct-2"; return s }(),
		"storefront": func() pcmCacheScope { s := base; s.Storefront = "tr"; return s }(),
		"quality":    func() pcmCacheScope { s := base; s.Quality = "hires"; return s }(),
		"render":     func() pcmCacheScope { s := base; s.Render = "binaural"; return s }(),
		"policy": func() pcmCacheScope {
			s := base
			s.Policy = policyScopeKey(playback.QualityPolicy{MaxSampleRate: 48000}, pcmRenderDefault)
			return s
		}(),
		"track": func() pcmCacheScope { s := base; s.TrackID = "456"; return s }(),
	}
	for name, variant := range variants {
		if variant.key() == key {
			t.Fatalf("%s change did not change cache key", name)
		}
	}
	// Case/spacing normalisation of the user-facing fields must not fragment keys.
	normalized := base
	normalized.AccountID = " ACCT-1 "
	normalized.Storefront = "US"
	normalized.Quality = " Lossless "
	if normalized.key() != key {
		t.Fatalf("normalised scope key = %q, want %q", normalized.key(), key)
	}
	if again := base.key(); again != key {
		t.Fatalf("key not stable: %q vs %q", again, key)
	}
}

func writeCachePart(t *testing.T, dir string, data []byte) string {
	t.Helper()
	f, err := os.CreateTemp(dir, "pcm-*.part")
	if err != nil {
		t.Fatalf("CreateTemp: %v", err)
	}
	if _, err := f.Write(data); err != nil {
		t.Fatalf("write part: %v", err)
	}
	if err := f.Close(); err != nil {
		t.Fatalf("close part: %v", err)
	}
	return f.Name()
}

func TestPcmCacheKeepLookupAndCorruptionEviction(t *testing.T) {
	dir := t.TempDir()
	cache := newPcmCache(dir, 64<<10)
	key := "k1"
	data := bytes.Repeat([]byte{0x5a}, 1024)
	meta := pcmCacheMeta{
		TrackID: "track-1", QualityQ: "lossless", Type: "flac", Codec: "flac",
		Quality: "lossless", RequestedQuality: "lossless", DurationMs: 1234,
	}
	part := writeCachePart(t, dir, data)
	keptPath, kept := cache.keep(key, meta, part, int64(len(data)))
	if !kept {
		t.Fatal("keep = false, want true")
	}
	if keptPath != cache.entryPath(key) {
		t.Fatalf("kept path = %q, want %q", keptPath, cache.entryPath(key))
	}
	if _, err := os.Stat(part); !os.IsNotExist(err) {
		t.Fatalf("part still exists after keep: %v", err)
	}

	f, got, hit := cache.open(key)
	if !hit {
		t.Fatal("open miss after keep")
	}
	if got.Size != int64(len(data)) || got.TrackID != "track-1" || got.Quality != "lossless" {
		t.Fatalf("meta = %+v", got)
	}
	raw := make([]byte, len(data))
	if _, err := f.Read(raw); err != nil {
		t.Fatalf("read cached: %v", err)
	}
	f.Close()
	if !bytes.Equal(raw, data) {
		t.Fatal("cached bytes differ from source")
	}

	// A complete entry is also a hit for a fresh cache instance backed by the
	// same directory (the restart path), verified against its sidecar hash.
	fresh := newPcmCache(dir, 64<<10)
	f2, _, hit := fresh.open(key)
	if !hit {
		t.Fatal("fresh cache missed a valid entry")
	}
	f2.Close()

	// Flip one byte: the hash check must reject and remove the pair.
	audioPath := cache.entryPath(key)
	corrupt := append([]byte(nil), data...)
	corrupt[len(corrupt)/2] ^= 0xff
	if err := os.WriteFile(audioPath, corrupt, 0o600); err != nil {
		t.Fatalf("corrupt entry: %v", err)
	}
	if f, _, hit := fresh.open(key); hit {
		f.Close()
		t.Fatal("corrupt entry served as cache hit")
	}
	if _, err := os.Stat(audioPath); !os.IsNotExist(err) {
		t.Fatalf("corrupt audio not evicted: %v", err)
	}
	if _, err := os.Stat(filepath.Join(dir, key+pcmCacheMetaExt)); !os.IsNotExist(err) {
		t.Fatalf("corrupt sidecar not evicted: %v", err)
	}
}

func TestPcmCacheLRUEvictionKeepsNewestAndLimitsSize(t *testing.T) {
	dir := t.TempDir()
	// Each file is 300 bytes <= limit/4 (300), so five files total 1500 > 1200.
	cache := newPcmCache(dir, 1200)
	data := bytes.Repeat([]byte{1}, 300)
	var keys []string
	for i := 0; i < 5; i++ {
		key := "entry-" + string(rune('a'+i))
		keys = append(keys, key)
		part := writeCachePart(t, dir, data)
		if _, kept := cache.keep(key, pcmCacheMeta{Type: "m4a", Codec: "alac"}, part, int64(len(data))); !kept {
			t.Fatalf("keep %s rejected", key)
		}
		// Distinct mod times make the LRU order deterministic.
		ts := time.Now().Add(time.Duration(i) * time.Second)
		_ = os.Chtimes(cache.entryPath(key), ts, ts)
	}
	stats := cache.stats()
	if stats.Bytes > 1200 {
		t.Fatalf("cache bytes %d exceeds limit 1200", stats.Bytes)
	}
	if stats.Entries != 4 {
		t.Fatalf("entries = %d, want 4 (oldest evicted)", stats.Entries)
	}
	if f, _, hit := cache.open(keys[0]); hit {
		f.Close()
		t.Fatalf("oldest entry %s survived eviction", keys[0])
	}
	for _, key := range keys[1:] {
		f, _, hit := cache.open(key)
		if !hit {
			t.Fatalf("newer entry %s was evicted", key)
		}
		f.Close()
	}
	// Opening an old entry marks it recent; the next insert must drop another.
	if f, _, hit := cache.open(keys[1]); !hit {
		t.Fatal("entry b missing")
	} else {
		f.Close()
	}
	part := writeCachePart(t, dir, data)
	if _, kept := cache.keep("entry-f", pcmCacheMeta{Type: "m4a", Codec: "alac"}, part, int64(len(data))); !kept {
		t.Fatal("keep entry-f rejected")
	}
	if f, _, hit := cache.open(keys[1]); !hit {
		t.Fatal("recently played entry was evicted instead of a colder one")
	} else {
		f.Close()
	}
	if f, _, hit := cache.open(keys[2]); hit {
		f.Close()
		t.Fatal("cold entry c survived eviction")
	}
}

func TestPcmCacheRejectsOversizeAndDisabled(t *testing.T) {
	dir := t.TempDir()
	cache := newPcmCache(dir, 1000)
	big := bytes.Repeat([]byte{2}, 400) // > limit/4
	part := writeCachePart(t, dir, big)
	if _, kept := cache.keep("big", pcmCacheMeta{Type: "m4a", Codec: "alac"}, part, int64(len(big))); kept {
		t.Fatal("oversize file kept")
	}
	if _, err := os.Stat(part); err != nil {
		t.Fatalf("rejected part should remain for the caller to clean: %v", err)
	}
	os.Remove(part)

	disabled := newPcmCache(t.TempDir(), 0)
	if disabled.canKeep(100) || disabled.beginPart(100) != nil {
		t.Fatal("disabled cache accepted a part")
	}

	cache.setLimit(64)
	if stats := cache.stats(); stats.LimitBytes != 64 || stats.Entries != 0 {
		t.Fatalf("stats after shrink = %+v", stats)
	}
	cache.clear()
	if stats := cache.stats(); stats.Entries != 0 || stats.Bytes != 0 {
		t.Fatalf("stats after clear = %+v", stats)
	}
}

func TestPcmCachePrunesOrphansMetaAndStaleParts(t *testing.T) {
	dir := t.TempDir()
	cache := newPcmCache(dir, 64<<10)
	orphanAudio := filepath.Join(dir, "orphan"+pcmCacheAudioExt)
	if err := os.WriteFile(orphanAudio, []byte("audio"), 0o600); err != nil {
		t.Fatal(err)
	}
	orphanMeta := filepath.Join(dir, "metalone"+pcmCacheMetaExt)
	if err := os.WriteFile(orphanMeta, []byte("{bad"), 0o600); err != nil {
		t.Fatal(err)
	}
	stalePart := writeCachePart(t, dir, []byte("partial"))
	old := time.Now().Add(-2 * time.Hour)
	if err := os.Chtimes(stalePart, old, old); err != nil {
		t.Fatal(err)
	}
	freshPart := writeCachePart(t, dir, []byte("fresh"))
	cache.setLimit(64 << 10)
	for _, path := range []string{orphanAudio, orphanMeta, stalePart} {
		if _, err := os.Stat(path); !os.IsNotExist(err) {
			t.Fatalf("%s not pruned: %v", filepath.Base(path), err)
		}
	}
	if _, err := os.Stat(freshPart); err != nil {
		t.Fatalf("fresh part removed: %v", err)
	}
}

func TestFlacPcmSourceKeepCachesCompleteStreamAndNotCancelled(t *testing.T) {
	raw := loadTestFLAC(t)
	srv := serveFLAC(t, raw, true)
	dir := t.TempDir()
	cache := newPcmCache(dir, 8<<20)
	key := "flac-stream"
	meta := pcmCacheMeta{TrackID: "track-flac", QualityQ: "lossless", Type: "flac", Codec: "flac"}
	keep := cache.keeper(key, meta)

	src, err := startPcmSourceKeep(context.Background(), dir, srv.URL, int64(len(raw)), nil, nil, srv.Client(), nil, keep)
	if err != nil {
		t.Fatalf("startPcmSourceKeep: %v", err)
	}
	if err := src.wait(context.Background()); err != nil {
		src.close()
		t.Fatalf("wait: %v", err)
	}
	src.close()

	f, got, hit := cache.open(key)
	if !hit {
		t.Fatal("completed FLAC stream was not kept")
	}
	defer f.Close()
	if got.Size != int64(len(raw)) || got.Type != "flac" {
		t.Fatalf("cached meta = %+v", got)
	}
	content, err := os.ReadFile(cache.entryPath(key))
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(content, raw) {
		t.Fatal("cached FLAC differs from served bytes")
	}
	leftovers, _ := filepath.Glob(filepath.Join(dir, "pcm-*.part"))
	if len(leftovers) != 0 {
		t.Fatalf("kept stream left parts behind: %v", leftovers)
	}

	// A transfer cancelled before completion must not become a cache entry.
	src2, err := startPcmSourceKeep(context.Background(), dir, srv.URL, int64(len(raw)), nil, nil, srv.Client(), nil, cache.keeper("flac-abort", meta))
	if err != nil {
		t.Fatalf("startPcmSourceKeep(abort): %v", err)
	}
	src2.close()
	if f, _, hit := cache.open("flac-abort"); hit {
		f.Close()
		t.Fatal("cancelled stream was cached")
	}
}

func TestOpenCachedFlacSourceDecodesAndKeepsFile(t *testing.T) {
	raw := loadTestFLAC(t)
	dir := t.TempDir()
	cache := newPcmCache(dir, 8<<20)
	part := writeCachePart(t, dir, raw)
	key := "flac-decode"
	if _, kept := cache.keep(key, pcmCacheMeta{Type: "flac", Codec: "flac", Quality: "lossless"}, part, int64(len(raw))); !kept {
		t.Fatal("keep rejected fixture")
	}
	f, meta, hit := cache.open(key)
	if !hit {
		t.Fatal("cache miss after keep")
	}
	dec, rendered, src, err := openCachedPCM(f, meta, pcmRenderDefault)
	if err != nil {
		t.Fatalf("openCachedPCM: %v", err)
	}
	if src == nil {
		t.Fatal("expected FLAC source")
	}
	if want := sourceRenderedAs("flac", meta.Quality); rendered != want {
		t.Fatalf("renderedAs = %q, want %q", rendered, want)
	}
	if dec.SampleRate() != 44100 || dec.Channels() != 2 || dec.Len() <= 0 {
		t.Fatalf("decoded facts = rate %d ch %d len %d", dec.SampleRate(), dec.Channels(), dec.Len())
	}
	buf := make([]float32, 64)
	if n, rerr := dec.Read(buf); n <= 0 || (rerr != nil && rerr != io.EOF) {
		t.Fatalf("Read = %d, %v", n, rerr)
	}
	// Closing the decoder and its source closes the cached file. It must
	// leave the entry in place so the next open is another offline hit.
	if err := dec.Close(); err != nil {
		t.Fatalf("close decoder: %v", err)
	}
	src.close()
	if _, err := os.Stat(cache.entryPath(key)); err != nil {
		t.Fatalf("cached entry removed when decoder closed: %v", err)
	}
	again, meta2, hit := cache.open(key)
	if !hit {
		t.Fatal("cache entry not reusable after close")
	}
	dec2, _, src2, err := openCachedPCM(again, meta2, pcmRenderDefault)
	if err != nil {
		t.Fatalf("second openCachedPCM: %v", err)
	}
	if src2 == nil {
		t.Fatal("expected FLAC source on reopen")
	}
	if err := dec2.Close(); err != nil {
		t.Fatalf("close second decoder: %v", err)
	}
	src2.close()
}

func TestOpenCachedMP4DecodesWithoutNetworkAndKeepsFile(t *testing.T) {
	raw, err := os.ReadFile(filepath.Join("testdata", "tones_48k_5p1_384k.eac3.mp4"))
	if err != nil {
		t.Fatalf("testdata: %v", err)
	}
	dir := t.TempDir()
	cache := newPcmCache(dir, 8<<20)
	part := writeCachePart(t, dir, raw)
	key := "mp4-decode"
	meta := pcmCacheMeta{
		Type: "m4a", Codec: "ec3", Quality: "atmos-ec3", RequestedQuality: "atmos-ec3",
		Atmos: true, SampleRate: 48000, BitRate: 384000, DurationMs: 1000, Render: string(pcmRenderMultichannel),
	}
	if _, kept := cache.keep(key, meta, part, int64(len(raw))); !kept {
		t.Fatal("keep rejected fixture")
	}
	f, got, hit := cache.open(key)
	if !hit {
		t.Fatal("cache miss after keep")
	}
	dec, rendered, src, err := openCachedPCM(f, got, pcmRenderMultichannel)
	if err != nil {
		t.Fatalf("openCachedPCM(mp4): %v", err)
	}
	if src != nil {
		t.Fatal("MP4 cache open should not produce a pcmSource")
	}
	if rendered != renderedMultichannel {
		t.Fatalf("renderedAs = %q, want %q", rendered, renderedMultichannel)
	}
	if dec.SampleRate() != 48000 || dec.Channels() != 6 {
		t.Fatalf("decoded facts = rate %d ch %d", dec.SampleRate(), dec.Channels())
	}
	buf := make([]float32, 6*256)
	if n, rerr := dec.Read(buf); n <= 0 || (rerr != nil && rerr != io.EOF) {
		_ = dec.Close()
		t.Fatalf("Read = %d, %v", n, rerr)
	}
	if err := dec.Close(); err != nil {
		t.Fatalf("close decoder: %v", err)
	}
	if _, err := os.Stat(cache.entryPath(key)); err != nil {
		t.Fatalf("cached entry removed when decoder closed: %v", err)
	}
	again, meta2, hit := cache.open(key)
	if !hit {
		t.Fatal("cache entry not reusable after close")
	}
	dec2, _, _, err := openCachedPCM(again, meta2, pcmRenderMultichannel)
	if err != nil {
		t.Fatalf("second openCachedPCM(mp4): %v", err)
	}
	if err := dec2.Close(); err != nil {
		t.Fatalf("close second decoder: %v", err)
	}
}

func TestPcmCacheMetadataStreamRoundTrip(t *testing.T) {
	st := &playback.Stream{
		RequestedQuality: "hires",
		FallbackReason:   playback.FallbackUnavailable,
		Type:             "m4a",
		Codec:            "alac",
		SampleRate:       96000,
		BitDepth:         24,
		BitRate:          4000000,
		Atmos:            true,
		NoAtmos:          false,
		Quality:          "lossless",
	}
	meta := newPcmCacheMeta(pcmCacheScope{AccountID: "a", Storefront: "tr", Quality: "hires", TrackID: "t"}, st, pcmRenderBinaural)
	meta.Size = 1234
	back := meta.stream()
	if back.Type != st.Type || back.Codec != st.Codec || back.SampleRate != st.SampleRate ||
		back.BitDepth != st.BitDepth || back.BitRate != st.BitRate || back.Quality != st.Quality ||
		back.RequestedQuality != st.RequestedQuality || back.FallbackReason != st.FallbackReason ||
		back.Atmos != st.Atmos || back.Size != 1234 {
		t.Fatalf("round trip mismatch: %+v -> %+v", st, back)
	}
	raw, err := json.Marshal(meta)
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(strings.ToLower(string(raw)), "url") || strings.Contains(string(raw), "headers") {
		t.Fatalf("sidecar must not carry network fields: %s", raw)
	}
	var backMeta pcmCacheMeta
	if err := json.Unmarshal(raw, &backMeta); err != nil {
		t.Fatalf("sidecar round trip: %v", err)
	}
	if backMeta.Size != meta.Size || backMeta.Render != meta.Render ||
		backMeta.QualityQ != meta.QualityQ || backMeta.Codec != meta.Codec || backMeta.Atmos != meta.Atmos {
		t.Fatalf("sidecar round trip mismatch: %+v", backMeta)
	}
}
