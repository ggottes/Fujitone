package fujitone

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"

	"github.com/SyngUp/amcore-hiro-go/playback"
)

func TestParseQualityPolicy(t *testing.T) {
	cases := []struct {
		raw     string
		mode    playback.QualityMode
		maxRate int
		wantErr bool
	}{
		{"", playback.PreferQuality, 0, false},
		{"{}", playback.PreferQuality, 0, false},
		{`{"mode":"strict","maxSampleRate":48000}`, playback.Strict, 48000, false},
		{`{"mode":"stable"}`, playback.PreferStability, 0, false},
		{`{"mode":"nonsense"}`, "", 0, true},
		{`{"maxBitDepth":-1}`, "", 0, true},
		{`{`, "", 0, true},
	}
	for _, tc := range cases {
		got, err := parseQualityPolicy(tc.raw)
		if tc.wantErr {
			if err == nil {
				t.Fatalf("parseQualityPolicy(%q) = %+v, want error", tc.raw, got)
			}
			var fe *Error
			if !asError(err, &fe) || fe.Code != CodeQuality {
				t.Fatalf("parseQualityPolicy(%q) error = %v, want code %q", tc.raw, err, CodeQuality)
			}
			continue
		}
		if err != nil {
			t.Fatalf("parseQualityPolicy(%q): %v", tc.raw, err)
		}
		if got.Mode != tc.mode || got.MaxSampleRate != tc.maxRate {
			t.Fatalf("parseQualityPolicy(%q) = %+v, want mode=%q maxRate=%d", tc.raw, got, tc.mode, tc.maxRate)
		}
	}
}

func asError(err error, dst **Error) bool {
	if e, ok := err.(*Error); ok {
		*dst = e
		return true
	}
	return false
}

func TestStreamJSONPolicyDiagnostics(t *testing.T) {
	st := &playback.Stream{
		RequestedQuality: "hires",
		Quality:          "lossless",
		FallbackReason:   playback.FallbackUnavailable,
		Type:             "m4a",
		Codec:            "alac",
		SampleRate:       48000,
		BitDepth:         24,
		BitRate:          2500000,
		Atmos:            false,
		NoAtmos:          true,
	}
	out := toStreamJSONPolicy(st, "123", "catalog", "hires", playback.QualityPolicy{Mode: playback.Strict})
	if out.PolicyMode != "strict" || out.FallbackReason != "unavailable" || out.NoAtmos != true ||
		out.RequestedQuality != "hires" || out.Quality != "lossless" || out.Codec != "alac" {
		t.Fatalf("unexpected diagnostics: %+v", out)
	}
	if out.RequestedQuality == "" || out.SampleRate != 48000 || out.BitDepth != 24 {
		t.Fatalf("selection facts lost: %+v", out)
	}
}

func loadTestFLAC(t *testing.T) []byte {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("testdata", "sine_16_stereo.flac"))
	if err != nil {
		t.Fatalf("testdata: %v", err)
	}
	return raw
}

func serveFLAC(t *testing.T, raw []byte, contentLength bool) *httptest.Server {
	t.Helper()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") == "Bearer expired" {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		if contentLength {
			w.Header().Set("Content-Length", intToString(int64(len(raw))))
		}
		w.Header().Set("Content-Type", "audio/flac")
		w.WriteHeader(http.StatusOK)
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
		_, _ = w.Write(raw)
	}))
	t.Cleanup(srv.Close)
	return srv
}

func intToString(n int64) string {
	if n == 0 {
		return "0"
	}
	var buf [20]byte
	i := len(buf)
	for n > 0 {
		i--
		buf[i] = byte('0' + n%10)
		n /= 10
	}
	return string(buf[i:])
}

func readAllFrames(t *testing.T, dec pcmDecoder) []float32 {
	t.Helper()
	var out []float32
	buf := make([]float32, 4096*dec.Channels())
	for {
		n, err := dec.Read(buf)
		if n > 0 {
			out = append(out, buf[:n]...)
		}
		if err != nil {
			if err.Error() == "EOF" {
				break
			}
			t.Fatalf("Read: %v", err)
		}
		if n == 0 {
			break
		}
	}
	return out
}

func TestFlacPCMStreamDecodeAndSeek(t *testing.T) {
	raw := loadTestFLAC(t)
	srv := serveFLAC(t, raw, true)
	src, err := startPcmSource(context.Background(), t.TempDir(), srv.URL, int64(len(raw)), nil, nil, srv.Client(), nil)
	if err != nil {
		t.Fatalf("startPcmSource: %v", err)
	}
	defer src.close()
	reader := &pcmSourceReader{src: src, ctx: context.Background()}
	dec, err := newFlacPCM(reader)
	if err != nil {
		t.Fatalf("newFlacPCM: %v", err)
	}
	if dec.SampleRate() != 44100 || dec.Channels() != 1 && dec.Channels() != 2 {
		// Fixture is 16-bit stereo 44.1 kHz; widening would mean a bad fixture.
		t.Logf("fixture format: %d Hz, %d channels, %d frames", dec.SampleRate(), dec.Channels(), dec.Len())
	}
	if dec.SampleRate() <= 0 || dec.Channels() < 1 || dec.Len() <= 0 {
		t.Fatalf("bad stream info: rate=%d ch=%d len=%d", dec.SampleRate(), dec.Channels(), dec.Len())
	}
	all := readAllFrames(t, dec)
	total := int64(len(all) / dec.Channels())
	if total != dec.Len() {
		t.Fatalf("decoded %d frames, STREAMINFO says %d", total, dec.Len())
	}
	target := total / 2
	if err := dec.SetPosition(target); err != nil {
		t.Fatalf("SetPosition(%d): %v", target, err)
	}
	buf := make([]float32, 256*dec.Channels())
	n, err := dec.Read(buf)
	if err != nil && err.Error() != "EOF" {
		t.Fatalf("Read after seek: %v", err)
	}
	if n == 0 {
		t.Fatal("Read after seek returned nothing")
	}
	want := all[target*int64(dec.Channels()) : target*int64(dec.Channels())+int64(n)]
	for i := range want {
		if buf[i] != want[i] {
			t.Fatalf("sample %d after seek = %v, want %v", i, buf[i], want[i])
		}
	}
}

func TestPcmSourceServesFirstChunkExactly(t *testing.T) {
	raw := loadTestFLAC(t)
	release := make(chan struct{})
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
		_, _ = w.Write(raw[:8500])
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
		<-release
		_, _ = w.Write(raw[8500:])
	}))
	t.Cleanup(srv.Close)
	src, err := startPcmSource(context.Background(), t.TempDir(), srv.URL, 0, nil, nil, srv.Client(), nil)
	if err != nil {
		t.Fatalf("startPcmSource: %v", err)
	}
	defer src.close()
	reader := &pcmSourceReader{src: src, ctx: context.Background()}
	buf := make([]byte, 64<<10)
	n, err := reader.Read(buf)
	close(release)
	if err != nil || n < 2000 {
		t.Fatalf("first read: n=%d err=%v", n, err)
	}
	for i := 0; i < 2000; i++ {
		if buf[i] != raw[i] {
			t.Fatalf("byte %d = %d, want %d", i, buf[i], raw[i])
		}
	}
}

func TestFlacPCMStreamUnknownLengthDecodesForward(t *testing.T) {
	raw := loadTestFLAC(t)
	release := make(chan struct{})
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
		_, _ = w.Write(raw[:8500])
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
		<-release
		_, _ = w.Write(raw[8500:])
	}))
	t.Cleanup(srv.Close)
	src, err := startPcmSource(context.Background(), t.TempDir(), srv.URL, 0, nil, nil, srv.Client(), nil)
	if err != nil {
		t.Fatalf("startPcmSource: %v", err)
	}
	defer src.close()
	reader := &pcmSourceReader{src: src, ctx: context.Background()}
	dec, err := newFlacPCM(reader)
	if err != nil {
		close(release)
		t.Fatalf("newFlacPCM: %v", err)
	}
	if err := dec.SetPosition(100); err == nil {
		close(release)
		t.Fatal("SetPosition succeeded on an unknown-length stream")
	}
	close(release)
	all := readAllFrames(t, dec)
	if len(all) == 0 {
		t.Fatal("no audio decoded from unknown-length FLAC")
	}
}

func TestFlacPCMStreamRefreshesExpiredURL(t *testing.T) {
	raw := loadTestFLAC(t)
	srv := serveFLAC(t, raw, true)
	refreshed := make(chan bool, 1)
	refresh := func(ctx context.Context) (*playback.Stream, error) {
		refreshed <- true
		return &playback.Stream{
			URL:     srv.URL,
			Size:    int64(len(raw)),
			Headers: http.Header{"Authorization": {"Bearer fresh"}},
		}, nil
	}
	startHeaders := http.Header{"Authorization": {"Bearer expired"}}
	src, err := startPcmSource(context.Background(), t.TempDir(), srv.URL, int64(len(raw)), startHeaders, nil, srv.Client(), refresh)
	if err != nil {
		t.Fatalf("startPcmSource: %v", err)
	}
	defer src.close()
	reader := &pcmSourceReader{src: src, ctx: context.Background()}
	dec, err := newFlacPCM(reader)
	if err != nil {
		t.Fatalf("newFlacPCM after refresh: %v (source err: %v)", err, src.failure())
	}
	all := readAllFrames(t, dec)
	if len(all) == 0 {
		t.Fatal("no audio decoded")
	}
	select {
	case <-refreshed:
	default:
		t.Fatal("refresh callback was not called")
	}
}
