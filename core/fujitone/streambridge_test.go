package fujitone

import (
	"bytes"
	"context"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/SyngUp/amcore-hiro-go/playback"
)

// bridgeFixture is a bridge whose "remux" writes known bytes to the token's
// file, so the HTTP range contract can be tested without a real Apple stream.
type bridgeFixture struct {
	t      *testing.T
	bridge *streamBridge
	data   []byte
	calls  atomic.Int32
}

func newBridgeFixture(t *testing.T, size int) *bridgeFixture {
	t.Helper()
	bridge, err := newStreamBridge(t.TempDir())
	if err != nil {
		t.Fatalf("newStreamBridge: %v", err)
	}
	t.Cleanup(bridge.Close)
	data := make([]byte, size)
	for i := range data {
		data[i] = byte((i*31 + i/251) % 251)
	}
	f := &bridgeFixture{t: t, bridge: bridge, data: data}
	bridge.prepare = func(ctx context.Context, token string, st *playback.Stream) (string, error) {
		f.calls.Add(1)
		path := filepath.Join(bridge.dir, token+".m4a")
		if err := os.WriteFile(path, data, 0o600); err != nil {
			return "", err
		}
		return path, nil
	}
	return f
}

func (f *bridgeFixture) serve(trackID string) string {
	f.t.Helper()
	st := &playback.Stream{
		URL:      "http://127.0.0.1:1/song/" + trackID + ".m4a",
		Duration: 3 * time.Minute,
		Quality:  "high",
	}
	url := f.bridge.serve("acc", trackID, "high", st, nil)
	if url == "" {
		f.t.Fatalf("serve(%s) returned no URL", trackID)
	}
	return url
}

func doRequest(t *testing.T, method, url, rangeHeader string) (*http.Response, []byte) {
	t.Helper()
	req, err := http.NewRequest(method, url, nil)
	if err != nil {
		t.Fatalf("new request: %v", err)
	}
	if rangeHeader != "" {
		req.Header.Set("Range", rangeHeader)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("%s %s: %v", method, url, err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatalf("read body: %v", err)
	}
	return resp, body
}

func TestStreamBridgeFullAndHead(t *testing.T) {
	f := newBridgeFixture(t, 64*1024)
	url := f.serve("song-full")

	resp, body := doRequest(t, http.MethodGet, url, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("GET status = %d, want 200", resp.StatusCode)
	}
	if got := resp.Header.Get("Content-Type"); got != "audio/mp4" {
		t.Fatalf("Content-Type = %q, want audio/mp4", got)
	}
	if got := resp.Header.Get("Accept-Ranges"); got != "bytes" {
		t.Fatalf("Accept-Ranges = %q, want bytes", got)
	}
	if resp.ContentLength != int64(len(f.data)) {
		t.Fatalf("Content-Length = %d, want %d", resp.ContentLength, len(f.data))
	}
	if !bytes.Equal(body, f.data) {
		t.Fatalf("GET body differs from the spooled file")
	}

	head, headBody := doRequest(t, http.MethodHead, url, "")
	if head.StatusCode != http.StatusOK {
		t.Fatalf("HEAD status = %d, want 200", head.StatusCode)
	}
	if head.ContentLength != int64(len(f.data)) {
		t.Fatalf("HEAD Content-Length = %d, want %d", head.ContentLength, len(f.data))
	}
	if len(headBody) != 0 {
		t.Fatalf("HEAD returned %d body bytes, want 0", len(headBody))
	}
}

func TestStreamBridgeRanges(t *testing.T) {
	const size = 100_000
	f := newBridgeFixture(t, size)
	url := f.serve("song-range")

	cases := []struct {
		name   string
		header string
		start  int64
		end    int64 // inclusive
	}{
		{"start", "bytes=0-9", 0, 9},
		{"middle", "bytes=1000-1999", 1000, 1999},
		{"open-ended", "bytes=99990-", 99990, size - 1},
		{"suffix", "bytes=-25", size - 25, size - 1},
		{"single-byte", "bytes=42-42", 42, 42},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			resp, body := doRequest(t, http.MethodGet, url, tc.header)
			if resp.StatusCode != http.StatusPartialContent {
				t.Fatalf("status = %d, want 206", resp.StatusCode)
			}
			wantRange := "bytes " + itoa64(tc.start) + "-" + itoa64(tc.end) + "/" + itoa64(size)
			if got := resp.Header.Get("Content-Range"); got != wantRange {
				t.Fatalf("Content-Range = %q, want %q", got, wantRange)
			}
			wantLen := tc.end - tc.start + 1
			if int64(len(body)) != wantLen {
				t.Fatalf("body length = %d, want %d", len(body), wantLen)
			}
			if !bytes.Equal(body, f.data[tc.start:tc.end+1]) {
				t.Fatalf("range body differs from the spooled file slice")
			}
		})
	}

	for _, header := range []string{"bytes=200000-", "bytes=200000-200010", "bytes=10-5", "bytes=abc", "items=0-5"} {
		t.Run("unsatisfiable-"+header, func(t *testing.T) {
			resp, _ := doRequest(t, http.MethodGet, url, header)
			if resp.StatusCode != http.StatusRequestedRangeNotSatisfiable {
				t.Fatalf("Range %q status = %d, want 416", header, resp.StatusCode)
			}
		})
	}
}

// A seek is a reopen with a Range header on the same URL: the bytes served
// after many seeks must stay consistent and the core must not decode again.
func TestStreamBridgeSeekConsistency(t *testing.T) {
	const size = 200_000
	f := newBridgeFixture(t, size)
	url := f.serve("song-seek")

	reassembled := make([]byte, 0, size)
	chunk := 4096
	for pos := 0; pos < size; pos += chunk {
		end := pos + chunk - 1
		if end >= size {
			end = size - 1
		}
		header := "bytes=" + itoa64(int64(pos)) + "-" + itoa64(int64(end))
		resp, body := doRequest(t, http.MethodGet, url, header)
		if resp.StatusCode != http.StatusPartialContent {
			t.Fatalf("seek to %d status = %d, want 206", pos, resp.StatusCode)
		}
		if !bytes.Equal(body, f.data[pos:end+1]) {
			t.Fatalf("seek to %d returned different bytes", pos)
		}
		reassembled = append(reassembled, body...)
	}
	if !bytes.Equal(reassembled, f.data) {
		t.Fatalf("reassembled data differs from the spooled file")
	}
	// A couple of backwards seeks too, as the scrubber would do.
	for _, pos := range []int64{150_000, 12_345, 199_992, 0} {
		resp, body := doRequest(t, http.MethodGet, url, "bytes="+itoa64(pos)+"-"+itoa64(pos+7))
		if resp.StatusCode != http.StatusPartialContent || !bytes.Equal(body, f.data[pos:pos+8]) {
			t.Fatalf("backwards seek to %d failed (status %d)", pos, resp.StatusCode)
		}
	}
	if got := f.calls.Load(); got != 1 {
		t.Fatalf("prepare calls after seeks = %d, want 1 (no re-resolve)", got)
	}
}

func TestStreamBridgeRefreshOnExpiredURL(t *testing.T) {
	bridge, err := newStreamBridge(t.TempDir())
	if err != nil {
		t.Fatalf("newStreamBridge: %v", err)
	}
	t.Cleanup(bridge.Close)
	data := []byte("freshly decoded progressive m4a bytes")
	var refreshed atomic.Int32
	var prepareCalls atomic.Int32
	bridge.prepare = func(ctx context.Context, token string, st *playback.Stream) (string, error) {
		prepareCalls.Add(1)
		if st.URL != "http://fresh.example/song.m4a" {
			return "", &bridgeSourceError{status: http.StatusUnauthorized}
		}
		path := filepath.Join(bridge.dir, token+".m4a")
		if err := os.WriteFile(path, data, 0o600); err != nil {
			return "", err
		}
		return path, nil
	}
	stale := &playback.Stream{URL: "http://stale.example/song.m4a", Duration: time.Minute, Quality: "high"}
	refresh := func(ctx context.Context) (*playback.Stream, error) {
		refreshed.Add(1)
		return &playback.Stream{URL: "http://fresh.example/song.m4a", Duration: time.Minute, Quality: "high"}, nil
	}
	url := bridge.serve("acc", "song-expired", "high", stale, refresh)
	if url == "" {
		t.Fatal("serve returned no URL")
	}
	resp, body := doRequest(t, http.MethodGet, url, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("GET status = %d, want 200", resp.StatusCode)
	}
	if !bytes.Equal(body, data) {
		t.Fatalf("body = %q, want refreshed decode", body)
	}
	if got := refreshed.Load(); got != 1 {
		t.Fatalf("refresh calls = %d, want 1", got)
	}
	if got := prepareCalls.Load(); got != 2 {
		t.Fatalf("prepare calls = %d, want 2 (stale then fresh)", got)
	}
}

func TestStreamBridgeFallsBackToHelperProxy(t *testing.T) {
	helperData := []byte(strings.Repeat("live-helper-fragment-", 64))
	helper := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/song.m4a" {
			http.NotFound(w, r)
			return
		}
		_, _ = w.Write(helperData)
	}))
	t.Cleanup(helper.Close)

	bridge, err := newStreamBridge(t.TempDir())
	if err != nil {
		t.Fatalf("newStreamBridge: %v", err)
	}
	t.Cleanup(bridge.Close)
	bridge.prepare = func(ctx context.Context, token string, st *playback.Stream) (string, error) {
		return "", errors.New("unsupported stream")
	}
	st := &playback.Stream{URL: helper.URL + "/song.m4a", Duration: time.Minute, Quality: "high"}
	url := bridge.serve("acc", "song-fallback", "high", st, nil)
	resp, body := doRequest(t, http.MethodGet, url, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("fallback GET status = %d, want 200", resp.StatusCode)
	}
	if !bytes.Equal(body, helperData) {
		t.Fatalf("fallback body differs from helper output")
	}
}

func TestStreamBridgeEvictsLeastRecentlyUsed(t *testing.T) {
	f := newBridgeFixture(t, 1024)
	for i := 0; i < bridgeMaxStreams; i++ {
		url := f.serve("song-" + itoa64(int64(i)))
		resp, _ := doRequest(t, http.MethodHead, url, "")
		if resp.StatusCode != http.StatusOK {
			t.Fatalf("HEAD song %d status = %d", i, resp.StatusCode)
		}
	}
	old := f.serve("song-0")
	// song-1 is now the least recently used (song-0 was just touched again).
	f.serve("song-extra")
	resp, _ := doRequest(t, http.MethodHead, old, "")
	if resp.StatusCode != http.StatusOK {
		// song-0 was touched by serve("song-0") then by the new serve it is
		// second oldest; make sure at least some old entry was evicted.
		t.Fatalf("recently used song-0 was evicted: status %d", resp.StatusCode)
	}
	entries, err := os.ReadDir(f.bridge.dir)
	if err != nil {
		t.Fatalf("readdir: %v", err)
	}
	if len(entries) > bridgeMaxStreams {
		t.Fatalf("%d spooled files on disk, want at most %d", len(entries), bridgeMaxStreams)
	}
}

func TestStreamBridgeClosedAndEligibility(t *testing.T) {
	bridge, err := newStreamBridge(t.TempDir())
	if err != nil {
		t.Fatalf("newStreamBridge: %v", err)
	}
	st := &playback.Stream{URL: "http://127.0.0.1:1/song.m4a", Duration: time.Minute, Quality: "high"}
	if url := bridge.serve("acc", "song", "high", st, nil); url == "" {
		t.Fatal("serve before Close returned empty URL")
	}
	bridge.Close()
	if again := bridge.serve("acc", "song2", "high", st, nil); again != "" {
		t.Fatalf("serve after Close = %q, want empty", again)
	}

	if bridgeEligible("ra.123", &playback.Stream{URL: "http://x", Duration: time.Minute}) {
		t.Fatal("radio track must not use the bridge")
	}
	if bridgeEligible("123", &playback.Stream{URL: "http://x", Duration: time.Minute, Quality: "live"}) {
		t.Fatal("live stream must not use the bridge")
	}
	if bridgeEligible("123", &playback.Stream{URL: "http://x"}) {
		t.Fatal("stream with no duration must not use the bridge")
	}
	if !bridgeEligible("123", st) {
		t.Fatal("finite song should use the bridge")
	}
}

func TestStreamBridgeHelperAuthError(t *testing.T) {
	helper := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Error(w, "expired", http.StatusForbidden)
	}))
	t.Cleanup(helper.Close)
	bridge, err := newStreamBridge(t.TempDir())
	if err != nil {
		t.Fatalf("newStreamBridge: %v", err)
	}
	t.Cleanup(bridge.Close)
	st := &playback.Stream{URL: helper.URL + "/song.m4a", Duration: time.Minute}
	_, err = bridge.prepareProgressive(context.Background(), "tok", st)
	if err == nil || !bridgeAuthFailure(err) {
		t.Fatalf("prepareProgressive error = %v, want auth failure", err)
	}
}

func itoa64(v int64) string {
	if v == 0 {
		return "0"
	}
	neg := v < 0
	if neg {
		v = -v
	}
	var buf [24]byte
	i := len(buf)
	for v > 0 {
		i--
		buf[i] = byte('0' + v%10)
		v /= 10
	}
	if neg {
		i--
		buf[i] = '-'
	}
	return string(buf[i:])
}
