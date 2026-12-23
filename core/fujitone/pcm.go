package fujitone

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	"math"
	"path/filepath"
	"strings"
	"sync"

	flac "github.com/tphakala/go-flac"
	flacpcm "github.com/tphakala/go-flac/pcm"

	"github.com/SyngUp/amcore-hiro-go/playback"
	"github.com/SyngUp/amcore-hiro-go/player"
)

// streamJSON describes a resolved stream without leaking the signed URL to
// the UI. The URL stays inside Go and is used only for the transfer.
type streamJSON struct {
	ID               string `json:"id"`
	Kind             string `json:"kind"`
	RequestedQuality string `json:"requestedQuality,omitempty"`
	Quality          string `json:"quality,omitempty"`
	FallbackReason   string `json:"fallbackReason,omitempty"`
	Type             string `json:"type,omitempty"`
	Codec            string `json:"codec,omitempty"`
	SampleRate       int    `json:"sampleRate,omitempty"`
	BitDepth         int    `json:"bitDepth,omitempty"`
	BitRate          int    `json:"bitRate,omitempty"`
	Atmos            bool   `json:"atmos,omitempty"`
	NoAtmos          bool   `json:"noAtmos,omitempty"`
	DurationMs       int64  `json:"durationMs,omitempty"`
	Size             int64  `json:"size,omitempty"`
	// PolicyMode echoes the quality policy mode the selection ran under
	// ("" = prefer quality, "strict", "stable"). Selection facts above
	// (requested -> actual, fallback reason) complete the diagnostics.
	PolicyMode string `json:"policyMode,omitempty"`
	// SoundCheckGainDb is Apple's Sound Check normalization gain in dB (the
	// offset from the track's measured loudness to Apple's -16 LKFS target);
	// LoudnessLkfs is that measured loudness. Both come from the track's
	// ISO BMFF loudness metadata when Apple supplies it.
	SoundCheckGainDb float64 `json:"soundCheckGainDb,omitempty"`
	LoudnessLkfs     float64 `json:"loudnessLkfs,omitempty"`
}

func soundCheckFields(st *playback.Stream) (gainDb, lkfs float64) {
	if st == nil || st.Loudness == nil {
		return 0, 0
	}
	return st.Loudness.SoundCheckGain(), st.Loudness.LKFS
}

func toStreamJSON(st *playback.Stream, id string, kind string, quality string) streamJSON {
	return toStreamJSONPolicy(st, id, kind, quality, playback.QualityPolicy{})
}

func toStreamJSONPolicy(st *playback.Stream, id string, kind string, quality string, policy playback.QualityPolicy) streamJSON {
	gainDb, lkfs := soundCheckFields(st)
	out := streamJSON{
		ID:               id,
		Kind:             kind,
		RequestedQuality: st.RequestedQuality,
		Quality:          st.Quality,
		FallbackReason:   string(st.FallbackReason),
		Type:             st.Type,
		Codec:            st.Codec,
		SampleRate:       st.SampleRate,
		BitDepth:         st.BitDepth,
		BitRate:          st.BitRate,
		Atmos:            st.Atmos,
		NoAtmos:          st.NoAtmos,
		DurationMs:       st.Duration.Milliseconds(),
		Size:             st.Size,
		PolicyMode:       string(policy.Mode),
		SoundCheckGainDb: gainDb,
		LoudnessLkfs:     lkfs,
	}
	if out.RequestedQuality == "" {
		out.RequestedQuality = quality
	}
	return out
}

// streamURLJSON is the reply of the streamUrl endpoint. The URL it carries is
// the core's own loopback helper (never a signed Apple URL), so it is safe to
// hand to the phone's player.
type streamURLJSON struct {
	ID               string            `json:"id"`
	URL              string            `json:"url"`
	Headers          map[string]string `json:"headers,omitempty"`
	Type             string            `json:"type,omitempty"`
	Codec            string            `json:"codec,omitempty"`
	RequestedQuality string            `json:"requestedQuality,omitempty"`
	Quality          string            `json:"quality,omitempty"`
	FallbackReason   string            `json:"fallbackReason,omitempty"`
	SampleRate       int               `json:"sampleRate,omitempty"`
	BitDepth         int               `json:"bitDepth,omitempty"`
	BitRate          int               `json:"bitRate,omitempty"`
	Atmos            bool              `json:"atmos,omitempty"`
	NoAtmos          bool              `json:"noAtmos,omitempty"`
	DurationMs       int64             `json:"durationMs,omitempty"`
	Size             int64             `json:"size,omitempty"`
	PolicyMode       string            `json:"policyMode,omitempty"`
	SoundCheckGainDb float64           `json:"soundCheckGainDb,omitempty"`
	LoudnessLkfs     float64           `json:"loudnessLkfs,omitempty"`
}

// streamURL resolves trackID and returns a playable URL plus format facts for
// the Android player's resolving data source.
func (c *Core) streamURL(accountID, trackID, quality string) *Result {
	return c.streamURLPolicy(accountID, trackID, quality, playback.QualityPolicy{})
}

func (c *Core) streamURLPolicy(accountID, trackID, quality string, policy playback.QualityPolicy) *Result {
	id := trimSpace(trackID)
	if id == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
	}
	q := trimSpace(quality)
	st, err := c.resolvePlaybackPolicy(accountCtx(accountID), accountID, id, q, policy)
	if err != nil {
		return fail(err)
	}
	if st == nil || (trimSpace(st.URL) == "" && st.Open == nil) {
		return fail(&Error{Code: CodePlayback, Message: "Could not resolve this song.", Detail: "empty stream"})
	}
	headers := map[string]string{}
	playURL := st.URL
	// Finite songs keep the bridge for downloads and video previews, which
	// need a plain HTTP URL with length and byte ranges. Playback of finite
	// Apple audio no longer comes through here: the phone feeds Go PCM
	// through the virtual WAV source instead.
	if bridgeURL := c.streamBridgeURL(accountID, id, q, st); bridgeURL != "" {
		playURL = bridgeURL
	} else {
		for k, vs := range st.Headers {
			if len(vs) == 0 {
				continue
			}
			joined := ""
			for i, v := range vs {
				if i > 0 {
					joined += ", "
				}
				joined += v
			}
			headers[k] = joined
		}
	}
	base := toStreamJSONPolicy(st, id, string(playback.KindCatalog), q, policy)
	return ok(streamURLJSON{
		ID:               base.ID,
		URL:              playURL,
		Headers:          headers,
		Type:             base.Type,
		Codec:            base.Codec,
		RequestedQuality: base.RequestedQuality,
		Quality:          base.Quality,
		FallbackReason:   base.FallbackReason,
		SampleRate:       base.SampleRate,
		BitDepth:         base.BitDepth,
		BitRate:          base.BitRate,
		Atmos:            base.Atmos,
		NoAtmos:          base.NoAtmos,
		DurationMs:       base.DurationMs,
		Size:             base.Size,
		PolicyMode:       base.PolicyMode,
		SoundCheckGainDb: base.SoundCheckGainDb,
		LoudnessLkfs:     base.LoudnessLkfs,
	})
}

func streamRequest(trackID, quality string) playback.Request {
	return streamRequestPolicy(trackID, quality, playback.QualityPolicy{})
}

func streamRequestPolicy(trackID, quality string, policy playback.QualityPolicy) playback.Request {
	return playback.Request{
		ID:      trackID,
		Kind:    playback.KindCatalog,
		Quality: quality,
		Policy:  policy,
	}
}

// Resolve asks Apple Music for a playable rendition of trackID at quality
// (e.g. "efficient", "high", "lossless", "hires", "atmos-headphones",
// "atmos-speakers"). It returns only metadata; the signed URL never crosses
// the bridge. Network call: run it off the main thread.
func (c *Core) Resolve(accountID, trackID, quality string) *Result {
	return c.ResolvePolicy(accountID, trackID, quality, "")
}

// ResolvePolicy is Resolve under an explicit quality policy JSON document.
func (c *Core) ResolvePolicy(accountID, trackID, quality, policyJSON string) *Result {
	id := trimSpace(trackID)
	if id == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
	}
	policy, err := parseQualityPolicy(policyJSON)
	if err != nil {
		return fail(err)
	}
	q := trimSpace(quality)
	st, err := c.resolvePlaybackPolicy(accountCtx(accountID), accountID, id, q, policy)
	if err != nil {
		return fail(err)
	}
	if st == nil {
		return fail(&Error{Code: CodePlayback, Message: "Could not resolve this song.", Detail: "empty stream"})
	}
	return ok(toStreamJSONPolicy(st, id, string(playback.KindCatalog), q, policy))
}

// StreamURLPolicy is streamURL under an explicit quality policy JSON document.
func (c *Core) StreamURLPolicy(accountID, trackID, quality, policyJSON string) *Result {
	policy, err := parseQualityPolicy(policyJSON)
	if err != nil {
		return fail(err)
	}
	return c.streamURLPolicy(accountID, trackID, quality, policy)
}

// pcmInfo is what the Kotlin PCM source needs to open a PCM session.
type pcmInfo struct {
	Handle           int     `json:"handle"`
	ID               string  `json:"id"`
	Codec            string  `json:"codec,omitempty"`
	Container        string  `json:"container,omitempty"`
	RequestedQuality string  `json:"requestedQuality,omitempty"`
	Quality          string  `json:"quality,omitempty"`
	FallbackReason   string  `json:"fallbackReason,omitempty"`
	SampleRate       int     `json:"sampleRate"`
	Channels         int     `json:"channels"`
	SourceBitDepth   int     `json:"sourceBitDepth,omitempty"`
	SourceBitRate    int     `json:"sourceBitRate,omitempty"`
	DurationMs       int64   `json:"durationMs,omitempty"`
	Frames           int64   `json:"frames,omitempty"`
	SampleFormat     string  `json:"sampleFormat"`
	Atmos            bool    `json:"atmos,omitempty"`
	NoAtmos          bool    `json:"noAtmos,omitempty"`
	PolicyMode       string  `json:"policyMode,omitempty"`
	SoundCheckGainDb float64 `json:"soundCheckGainDb,omitempty"`
	LoudnessLkfs     float64 `json:"loudnessLkfs,omitempty"`
}

// pcmDecoder is the format-independent face of the two decoders: the player's
// MP4 decoder and the local FLAC decoder fed by pcmSource.
type pcmDecoder interface {
	SampleRate() int
	Channels() int
	Len() int64
	Read(dst []float32) (int, error)
	SetPosition(frame int64) error
	Close() error
	setReadContext(ctx context.Context)
}

type mp4PCM struct {
	*player.DecodedStream
}

func (m mp4PCM) setReadContext(ctx context.Context) { m.DecodedStream.SetReadContext(ctx) }

type flacPCM struct {
	dec      *flacpcm.Decoder
	info     flac.StreamInfo
	seekable bool
	reader   *pcmSourceReader
	raw      []byte
	rem      [8]byte
	remLen   int
}

const flacInt32Scale = float32(1.0 / 2147483648.0)

func newFlacPCM(r *pcmSourceReader) (*flacPCM, error) {
	dec, err := flacpcm.NewDecoder(r, flacpcm.SkipMD5Verification(), flacpcm.WithConvertTo(32))
	if err != nil {
		return nil, err
	}
	info := dec.Info()
	if info.SampleRate <= 0 || info.Channels < 1 || info.Channels > 2 {
		return nil, errors.New("fujitone: unsupported flac stream format")
	}
	return &flacPCM{dec: dec, info: info, seekable: r.src.knownSize(), reader: r}, nil
}

func (f *flacPCM) SampleRate() int { return f.info.SampleRate }
func (f *flacPCM) Channels() int   { return f.info.Channels }

func (f *flacPCM) Len() int64 {
	if f.info.TotalSamples == 0 {
		return -1
	}
	return int64(f.info.TotalSamples)
}

func (f *flacPCM) setReadContext(ctx context.Context) { f.reader.setContext(ctx) }

func (f *flacPCM) SetPosition(frame int64) error {
	if !f.seekable {
		return flac.ErrSeekUnsupported
	}
	f.remLen = 0
	_, err := f.dec.SeekToSample(max(frame, 0))
	return err
}

func (f *flacPCM) Read(dst []float32) (int, error) {
	ch := f.info.Channels
	maxFrames := len(dst) / ch
	if maxFrames == 0 {
		return 0, nil
	}
	frames := min(maxFrames, 4096)
	frameBytes := ch * 4
	needBytes := frames * frameBytes
	if cap(f.raw) < needBytes {
		f.raw = make([]byte, needBytes)
	}
	buf := f.raw[:needBytes]
	filled := 0
	if f.remLen > 0 {
		copy(buf, f.rem[:f.remLen])
		filled = f.remLen
		f.remLen = 0
	}
	var readErr error
	for filled < frameBytes {
		n, err := f.dec.Read(buf[filled:])
		filled += n
		if err != nil {
			readErr = err
			break
		}
		if n == 0 {
			break
		}
	}
	completeFrames := filled / frameBytes
	completeBytes := completeFrames * frameBytes
	if leftover := filled - completeBytes; leftover > 0 {
		copy(f.rem[:], buf[completeBytes:filled])
		f.remLen = leftover
	}
	samples := completeFrames * ch
	if samples > 0 {
		for i := 0; i < samples; i++ {
			s := int32(binary.LittleEndian.Uint32(buf[i*4 : i*4+4]))
			dst[i] = float32(s) * flacInt32Scale
		}
		return samples, nil
	}
	if readErr != nil {
		return 0, readErr
	}
	return 0, io.EOF
}

func (f *flacPCM) Close() error { return nil }

type pcmHandle struct {
	// mu serializes decoder operations (Read, SetPosition, Close). Reads can
	// block on the network; a seek cancels the in-flight read through
	// readCancel before waiting for mu.
	mu         sync.Mutex
	stateMu    sync.Mutex
	dec        pcmDecoder
	cancel     context.CancelFunc
	src        *pcmSource
	info       pcmInfo
	closed     bool
	eof        bool
	pending    error
	readCancel context.CancelFunc
	interrupt  bool
}

var (
	errPcmClosed      = &Error{Code: CodeClosed, Message: "The player was closed."}
	errPcmInterrupted = &Error{Code: CodeInterrupted, Message: "Playback was interrupted."}
)

func trimSpace(s string) string {
	start, end := 0, len(s)
	for start < end && (s[start] == ' ' || s[start] == '\t' || s[start] == '\n' || s[start] == '\r') {
		start++
	}
	for end > start && (s[end-1] == ' ' || s[end-1] == '\t' || s[end-1] == '\n' || s[end-1] == '\r') {
		end--
	}
	return s[start:end]
}

// PcmOpen resolves trackID and starts streaming it as decoded, interleaved
// float32 PCM. It returns the pcmInfo envelope including the handle id that
// PcmRead, PcmSeek and PcmClose use. Network call: run it off the main thread.
func (c *Core) PcmOpen(accountID, trackID, quality string) *Result {
	return c.PcmOpenPolicy(accountID, trackID, quality, "")
}

// PcmOpenPolicy is PcmOpen under an explicit quality policy JSON document.
func (c *Core) PcmOpenPolicy(accountID, trackID, quality, policyJSON string) *Result {
	id := trimSpace(trackID)
	if id == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
	}
	policy, err := parseQualityPolicy(policyJSON)
	if err != nil {
		return fail(err)
	}
	cl, err := c.client()
	if err != nil {
		return fail(err)
	}
	session, err := c.playbackSession(accountID)
	if err != nil {
		return fail(err)
	}
	ctx := accountCtx(accountID)
	q := trimSpace(quality)
	st, err := c.resolvePlaybackPolicy(ctx, accountID, id, q, policy)
	if err != nil {
		return fail(err)
	}
	if st == nil || (trimSpace(st.URL) == "" && st.Open == nil) {
		return fail(&Error{Code: CodePlayback, Message: "Could not resolve this song.", Detail: "empty stream"})
	}
	req := streamRequestPolicy(id, q, policy)
	refresh := player.RefreshStream(session, req, st)

	// The transfer outlives this call, so give it its own cancellable
	// lifetime tied to the handle.
	dlCtx, cancel := context.WithCancel(context.Background())

	var (
		dec pcmDecoder
		src *pcmSource
	)
	container := strings.ToLower(strings.TrimSpace(st.Type))
	codec := strings.ToLower(strings.TrimSpace(st.Codec))
	if container == "flac" || container == "audio/flac" || codec == "flac" {
		src, err = startPcmSource(
			dlCtx,
			filepath.Join(c.rootDir, "cache", "pcm"),
			st.URL,
			st.Size,
			st.Headers,
			st.Open,
			cl.HTTPClient(),
			refresh,
		)
		if err != nil {
			cancel()
			return fail(err)
		}
		reader := &pcmSourceReader{src: src, ctx: dlCtx}
		fl, ferr := newFlacPCM(reader)
		if ferr != nil {
			cancel()
			src.close()
			return fail(ferr)
		}
		dec = fl
	} else {
		opts := player.DownloadOptions{
			Open:   st.Open,
			Client: cl.HTTPClient(),
			Header: st.Headers,
			Recovery: player.Recovery{
				Refresh: refresh,
			},
		}
		dl := player.StartDownload(dlCtx, st.URL, st.Size, nil, nil, opts)
		ms, oerr := player.OpenMP4Stream(dl)
		if oerr != nil {
			cancel()
			dl.Close()
			if cause := dl.Err(); cause != nil {
				oerr = cause
			}
			return fail(oerr)
		}
		dec = mp4PCM{DecodedStream: ms}
	}

	gainDb, lkfs := soundCheckFields(st)
	info := pcmInfo{
		ID:               id,
		Codec:            st.Codec,
		Container:        st.Type,
		RequestedQuality: st.RequestedQuality,
		Quality:          st.Quality,
		FallbackReason:   string(st.FallbackReason),
		SampleRate:       dec.SampleRate(),
		Channels:         dec.Channels(),
		SourceBitDepth:   st.BitDepth,
		SourceBitRate:    st.BitRate,
		DurationMs:       st.Duration.Milliseconds(),
		Frames:           dec.Len(),
		SampleFormat:     "f32le-interleaved",
		Atmos:            st.Atmos,
		NoAtmos:          st.NoAtmos,
		PolicyMode:       string(policy.Mode),
		SoundCheckGainDb: gainDb,
		LoudnessLkfs:     lkfs,
	}
	if info.RequestedQuality == "" {
		info.RequestedQuality = q
	}
	if info.SampleRate <= 0 {
		cancel()
		_ = dec.Close()
		if src != nil {
			src.close()
		}
		return fail(&Error{Code: CodePlayback, Message: "Could not resolve this song.", Detail: "decoder has no sample rate"})
	}

	c.mu.Lock()
	if c.closed {
		c.mu.Unlock()
		cancel()
		_ = dec.Close()
		if src != nil {
			src.close()
		}
		return fail(errPcmClosed)
	}
	if c.pcm == nil {
		c.pcm = make(map[int]*pcmHandle)
	}
	c.nextPcm++
	h := &pcmHandle{dec: dec, cancel: cancel, src: src}
	info.Handle = c.nextPcm
	h.info = info
	c.pcm[info.Handle] = h
	c.mu.Unlock()
	return ok(info)
}

func (c *Core) pcmHandle(id int) (*pcmHandle, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.closed {
		return nil, errPcmClosed
	}
	h := c.pcm[id]
	if h == nil {
		return nil, &Error{Code: CodePlayback, Message: "The player was closed."}
	}
	return h, nil
}

// PcmRead blocks until up to maxFrames frames of decoded audio are available
// and returns them as little-endian float32 samples interleaved per channel.
// It returns an empty slice at the end of the track. Calls are serialized per
// handle; a handle can be read from one goroutine while another seeks it.
func (c *Core) PcmRead(handle int, maxFrames int) ([]byte, error) {
	h, err := c.pcmHandle(handle)
	if err != nil {
		return nil, err
	}
	if maxFrames <= 0 {
		maxFrames = 4096
	}
	if maxFrames > 32768 {
		maxFrames = 32768
	}
	ch := h.info.Channels
	if ch <= 0 {
		ch = 2
	}
	buf := make([]float32, maxFrames*ch)

	h.stateMu.Lock()
	if h.closed {
		h.stateMu.Unlock()
		return nil, errPcmClosed
	}
	if h.pending != nil {
		err := h.pending
		h.pending = nil
		h.stateMu.Unlock()
		return nil, err
	}
	if h.eof {
		h.stateMu.Unlock()
		return nil, nil
	}
	h.stateMu.Unlock()

	h.mu.Lock()
	defer h.mu.Unlock()

	h.stateMu.Lock()
	if h.closed {
		h.stateMu.Unlock()
		return nil, errPcmClosed
	}
	if h.pending != nil {
		err := h.pending
		h.pending = nil
		h.stateMu.Unlock()
		return nil, err
	}
	if h.eof {
		h.stateMu.Unlock()
		return nil, nil
	}
	readCtx, cancel := context.WithCancel(context.Background())
	h.readCancel = cancel
	h.interrupt = false
	h.stateMu.Unlock()
	defer func() {
		h.stateMu.Lock()
		h.readCancel = nil
		h.stateMu.Unlock()
		cancel()
	}()

	if h.dec != nil {
		h.dec.setReadContext(readCtx)
	}
	n, rerr := h.dec.Read(buf)
	h.stateMu.Lock()
	interrupted := h.interrupt && readCtx.Err() != nil
	h.stateMu.Unlock()
	if interrupted {
		return nil, errPcmInterrupted
	}
	if n > 0 && rerr != nil && !errors.Is(rerr, io.EOF) {
		// Deliver what was decoded; the next call reports the failure.
		h.stateMu.Lock()
		h.pending = wrapErr(rerr)
		h.stateMu.Unlock()
	}
	if errors.Is(rerr, io.EOF) {
		h.stateMu.Lock()
		h.eof = true
		h.stateMu.Unlock()
	}
	if n > 0 {
		out := make([]byte, n*4)
		for i := 0; i < n; i++ {
			binary.LittleEndian.PutUint32(out[i*4:], math.Float32bits(buf[i]))
		}
		return out, nil
	}
	if rerr == nil || errors.Is(rerr, io.EOF) {
		return nil, nil
	}
	return nil, wrapErr(rerr)
}

// PcmSeek moves the PCM reader to positionMs milliseconds from the start.
func (c *Core) PcmSeek(handle int, positionMs int64) *Result {
	h, err := c.pcmHandle(handle)
	if err != nil {
		return fail(err)
	}
	if positionMs < 0 {
		positionMs = 0
	}
	rate := h.info.SampleRate
	if rate <= 0 {
		rate = 44100
	}
	frame := positionMs * int64(rate) / 1000

	// Wake an in-flight network read so the seek does not wait for the
	// buffered read to finish; the interrupted PcmRead reports CodeInterrupted
	// and Media3 reopens the source at the new position.
	h.stateMu.Lock()
	if h.closed {
		h.stateMu.Unlock()
		return fail(errPcmClosed)
	}
	h.interrupt = true
	cancel := h.readCancel
	h.stateMu.Unlock()
	if cancel != nil {
		cancel()
	}

	h.mu.Lock()
	defer h.mu.Unlock()
	h.stateMu.Lock()
	if h.closed {
		h.stateMu.Unlock()
		return fail(errPcmClosed)
	}
	h.interrupt = false
	h.eof = false
	h.pending = nil
	h.stateMu.Unlock()
	if serr := h.dec.SetPosition(frame); serr != nil {
		return fail(serr)
	}
	return ok(nil)
}

// PcmClose stops a PCM session and frees its download and decoder.
func (c *Core) PcmClose(handle int) bool {
	c.mu.Lock()
	h := c.pcm[handle]
	delete(c.pcm, handle)
	c.mu.Unlock()
	if h == nil {
		return false
	}
	h.release()
	return true
}

func (h *pcmHandle) release() {
	h.stateMu.Lock()
	if h.closed {
		h.stateMu.Unlock()
		return
	}
	h.closed = true
	cancelRead := h.readCancel
	h.stateMu.Unlock()
	if cancelRead != nil {
		cancelRead()
	}
	h.mu.Lock()
	dec := h.dec
	h.dec = nil
	h.mu.Unlock()
	if dec != nil {
		_ = dec.Close()
	}
	if h.cancel != nil {
		h.cancel()
	}
	if h.src != nil {
		h.src.close()
	}
}

// closePcmLocked stops every PCM session; called with c.mu held by Close.
func (c *Core) closePcmLocked() []*pcmHandle {
	out := make([]*pcmHandle, 0, len(c.pcm))
	for id, h := range c.pcm {
		out = append(out, h)
		delete(c.pcm, id)
	}
	return out
}
