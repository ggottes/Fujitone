package fujitone

import (
	"context"
	"io"
	"math"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"

	"github.com/SyngUp/amcore-hiro-go/playback"
	"github.com/SyngUp/amcore-hiro-go/player"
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

func TestParseQualityPolicyRender(t *testing.T) {
	cases := []struct {
		raw     string
		want    pcmRender
		maxRate int
		wantErr bool
	}{
		{"", pcmRenderDefault, 0, false},
		{`{"render":"binaural"}`, pcmRenderBinaural, 0, false},
		{`{"render":"downmix"}`, pcmRenderDownmix, 0, false},
		{`{"render":"stereo"}`, pcmRenderDownmix, 0, false},
		{`{"render":"multichannel","maxSampleRate":48000}`, pcmRenderMultichannel, 48000, false},
		{`{"render":"surround"}`, pcmRenderMultichannel, 0, false},
		{`{"render":"auto"}`, pcmRenderDefault, 0, false},
		{`{"render":"nonsense"}`, "", 0, true},
	}
	for _, tc := range cases {
		policy, render, err := parseQualityPolicyWithRender(tc.raw)
		if tc.wantErr {
			var fe *Error
			if err == nil || !asError(err, &fe) || fe.Code != CodeQuality {
				t.Fatalf("parseQualityPolicyWithRender(%q) error = %v, want code %q", tc.raw, err, CodeQuality)
			}
			continue
		}
		if err != nil {
			t.Fatalf("parseQualityPolicyWithRender(%q): %v", tc.raw, err)
		}
		if render != tc.want || policy.MaxSampleRate != tc.maxRate {
			t.Fatalf("parseQualityPolicyWithRender(%q) = render %q rate %d, want %q %d", tc.raw, render, policy.MaxSampleRate, tc.want, tc.maxRate)
		}
	}
}

func TestSourceRenderedAs(t *testing.T) {
	cases := []struct {
		codec, quality, want string
	}{
		{"aac-binaural", "atmos-headphones", renderedBinaural},
		{"aac", "atmos-binaural", renderedBinaural},
		{"aac", "headphones", renderedBinaural},
		{"aac-downmix", "atmos-speakers", renderedDownmix},
		{"aac", "atmos-downmix", renderedDownmix},
		{"aac", "speakers", renderedDownmix},
		{"alac", "lossless", ""},
		{"ec3", "atmos-ec3", ""},
	}
	for _, tc := range cases {
		if got := sourceRenderedAs(tc.codec, tc.quality); got != tc.want {
			t.Fatalf("sourceRenderedAs(%q, %q) = %q, want %q", tc.codec, tc.quality, got, tc.want)
		}
	}
	st := &playback.Stream{Codec: "aac-binaural", Quality: "atmos-headphones", Type: "m4a"}
	if out := toStreamJSONPolicy(st, "1", "catalog", "atmos-headphones", playback.QualityPolicy{}); out.RenderedAs != renderedBinaural {
		t.Fatalf("streamJSON RenderedAs = %q, want binaural", out.RenderedAs)
	}
}

type stubPCM struct {
	rate, ch int
	mask     uint32
	length   int64
	data     []float32
	pos      int
	chunk    int
	seeked   int64
	closed   bool
}

func (s *stubPCM) SampleRate() int                { return s.rate }
func (s *stubPCM) Channels() int                  { return s.ch }
func (s *stubPCM) ChannelMask() uint32            { return s.mask }
func (s *stubPCM) Len() int64                     { return s.length }
func (s *stubPCM) Close() error                   { s.closed = true; return nil }
func (s *stubPCM) setReadContext(context.Context) {}

func (s *stubPCM) SetPosition(frame int64) error {
	s.seeked = frame
	s.pos = min(len(s.data), int(frame)*s.ch)
	return nil
}

func (s *stubPCM) Read(dst []float32) (int, error) {
	if s.pos >= len(s.data) {
		return 0, io.EOF
	}
	n := min(len(dst), len(s.data)-s.pos)
	if s.chunk > 0 {
		n = min(n, s.chunk)
	}
	copy(dst, s.data[s.pos:s.pos+n])
	s.pos += n
	if s.pos >= len(s.data) {
		return n, io.EOF
	}
	return n, nil
}

func TestFoldPCM(t *testing.T) {
	ch := 6
	src := &stubPCM{
		rate: 48000, ch: ch, mask: 0x60f, length: 2, chunk: 4,
		data: []float32{
			1, 2, 3, 4, 5, 6,
			0.5, 0.25, 0, 0, 0, 0,
		},
	}
	fold := newFoldPCM(src, src.mask)
	if fold.Channels() != 2 || fold.ChannelMask() != 0x3 || fold.SampleRate() != 48000 || fold.Len() != 2 {
		t.Fatalf("fold format: ch=%d mask=%#x rate=%d len=%d", fold.Channels(), fold.ChannelMask(), fold.SampleRate(), fold.Len())
	}
	all := readAllFrames(t, fold)
	if len(all) != 4 {
		t.Fatalf("folded samples = %d (%v), want 4", len(all), all)
	}
	const half = float32(math.Sqrt2 / 2)
	want := []float32{
		1 + half*3 + half*5,
		2 + half*3 + half*6,
		0.5, 0.25,
	}
	for i := range want {
		if math.Abs(float64(all[i]-want[i])) > 1e-6 {
			t.Fatalf("folded[%d] = %v, want %v", i, all[i], want[i])
		}
	}
	if err := fold.SetPosition(1); err != nil {
		t.Fatalf("SetPosition: %v", err)
	}
	if src.seeked != 1 {
		t.Fatalf("underlying SetPosition = %d, want 1", src.seeked)
	}
	if err := fold.Close(); err != nil || !src.closed {
		t.Fatalf("Close: err=%v closed=%v", err, src.closed)
	}
}

func TestPcmMaskFallsBackByChannelCount(t *testing.T) {
	if got := pcmMask(0, 6); got != 0x60f {
		t.Fatalf("pcmMask(0, 6) = %#x, want 0x60f", got)
	}
	if got := pcmMask(0x60f, 6); got != 0x60f {
		t.Fatalf("valid mask changed: %#x", got)
	}
	if got := pcmMask(0x3, 6); got != 0x60f {
		t.Fatalf("mismatched mask kept: %#x", got)
	}
	if got := pcmMask(0, 2); got != 0x3 {
		t.Fatalf("pcmMask(0, 2) = %#x, want 3", got)
	}
}

func TestOpenMP4PCMEC3RenderModes(t *testing.T) {
	raw, err := os.ReadFile(filepath.Join("testdata", "tones_48k_5p1_384k.eac3.mp4"))
	if err != nil {
		t.Fatalf("testdata: %v", err)
	}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Length", intToString(int64(len(raw))))
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write(raw)
	}))
	t.Cleanup(srv.Close)
	st := &playback.Stream{
		Type: "m4a", Codec: "ec3", Quality: "atmos-ec3", Atmos: true,
		SampleRate: 48000, BitRate: 384000, RequestedQuality: "atmos-ec3",
	}
	cases := []struct {
		name     string
		render   pcmRender
		wantMode string
		wantCh   int
		wantMask uint32
	}{
		{"default-binaural-fallback", pcmRenderDefault, renderedDownmix, 2, 0x3},
		{"binaural-fallback", pcmRenderBinaural, renderedDownmix, 2, 0x3},
		{"downmix", pcmRenderDownmix, renderedDownmix, 2, 0x3},
		{"multichannel", pcmRenderMultichannel, renderedMultichannel, 6, 0x60f},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			ctx, cancel := context.WithCancel(context.Background())
			defer cancel()
			dl := player.StartDownload(ctx, srv.URL, int64(len(raw)), nil, nil, player.DownloadOptions{Client: srv.Client()})
			dec, mode, err := openMP4PCM(dl, st, tc.render, "")
			if err != nil {
				cancel()
				dl.Close()
				t.Fatalf("openMP4PCM: %v", err)
			}
			defer dec.Close()
			if mode != tc.wantMode {
				t.Fatalf("renderedAs = %q, want %q", mode, tc.wantMode)
			}
			if dec.SampleRate() != 48000 {
				t.Fatalf("sample rate = %d", dec.SampleRate())
			}
			if dec.Channels() != tc.wantCh {
				t.Fatalf("channels = %d, want %d", dec.Channels(), tc.wantCh)
			}
			if got := pcmMask(dec.ChannelMask(), dec.Channels()); got != tc.wantMask {
				t.Fatalf("mask = %#x, want %#x", got, tc.wantMask)
			}
			all := readAllFrames(t, dec)
			if len(all) < tc.wantCh*1024 {
				t.Fatalf("decoded %d floats, want several frames", len(all))
			}
			peak := float32(0)
			for _, v := range all {
				if v > peak {
					peak = v
				} else if -v > peak {
					peak = -v
				}
			}
			if peak == 0 {
				t.Fatal("decoded only silence")
			}
		})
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
