package fujitone

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	"math"
	"math/bits"
	"os"
	"path/filepath"
	"strings"
	"sync"

	flac "github.com/tphakala/go-flac"
	flacpcm "github.com/tphakala/go-flac/pcm"

	"github.com/SyngUp/amcore-hiro-go/playback"
	"github.com/SyngUp/amcore-hiro-go/player"
	"github.com/SyngUp/amcore-hiro-go/player/spatial"
)

// Playback mode names reported as renderedAs: what the listener actually
// gets after the source (Apple's binaural/downmix AAC, or the Go EC-3/JOC
// renderer) is done with it.
const (
	renderedBinaural     = "binaural"
	renderedDownmix      = "downmix"
	renderedMultichannel = "multichannel"
)

// sourceRenderedAs names the render Apple already applied to a stream before
// the PCM engine decodes it. Plain stereo/lossless renditions return "".
func sourceRenderedAs(codec, quality string) string {
	c := strings.ToLower(strings.TrimSpace(codec))
	q := strings.ToLower(strings.TrimSpace(quality))
	switch {
	case c == "aac-binaural" || strings.Contains(q, "atmos-binaural") ||
		q == "atmos-headphones" || q == "headphones":
		return renderedBinaural
	case c == "aac-downmix" || strings.Contains(q, "atmos-downmix") ||
		q == "atmos-speakers" || q == "speakers":
		return renderedDownmix
	}
	return ""
}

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
	// RenderedAs is the playback mode the source already applied
	// ("binaural"/"downmix") when Apple delivered an Atmos render.
	RenderedAs string `json:"renderedAs,omitempty"`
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
		RenderedAs:       sourceRenderedAs(st.Codec, st.Quality),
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
	RenderedAs       string            `json:"renderedAs,omitempty"`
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
		RenderedAs:       base.RenderedAs,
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
	RenderedAs       string  `json:"renderedAs,omitempty"`
	ChannelMask      uint32  `json:"channelMask,omitempty"`
}

// pcmDecoder is the format-independent face of the two decoders: the player's
// MP4 decoder and the local FLAC decoder fed by pcmSource.
type pcmDecoder interface {
	SampleRate() int
	Channels() int
	ChannelMask() uint32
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
func (m mp4PCM) ChannelMask() uint32                { return m.DecodedStream.ChannelMask() }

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

func (f *flacPCM) SampleRate() int     { return f.info.SampleRate }
func (f *flacPCM) Channels() int       { return f.info.Channels }
func (f *flacPCM) ChannelMask() uint32 { return 0 }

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

// defaultChannelMask is the WAVEFORMATEXTENSIBLE layout assumed for a
// multichannel stream whose decoder does not report speaker positions. The
// order matches what the player's EC-3 decoder produces (SMPTE 5.1/7.1).
func defaultChannelMask(channels int) uint32 {
	switch channels {
	case 1:
		return 0x4 // FC
	case 2:
		return 0x3 // FL FR
	case 3:
		return 0x7 // FL FR FC
	case 4:
		return 0x33 // FL FR BL BR
	case 5:
		return 0x37 // FL FR FC BL BR
	case 6:
		return 0x60f // FL FR FC LFE SL SR
	case 7:
		return 0x70f // FL FR FC LFE BC SL SR
	case 8:
		return 0x63f // FL FR FC LFE BL BR SL SR
	}
	return 0
}

// pcmMask keeps a decoder mask only when it describes exactly the channels
// that are present; otherwise it falls back to the default layout.
func pcmMask(mask uint32, channels int) uint32 {
	if mask != 0 && mask>>18 == 0 && bits.OnesCount32(mask) == channels {
		return mask
	}
	return defaultChannelMask(channels)
}

// foldWeights returns per-channel left/right gain pairs for a Lo/Ro stereo
// fold of an interleaved stream in WAVEFORMATEXTENSIBLE order. LFE is left
// out, the centre and surrounds go to both sides at -3 dB.
func foldWeights(channels int, mask uint32) (wl, wr []float32) {
	if mask == 0 || bits.OnesCount32(mask) != channels {
		mask = defaultChannelMask(channels)
	}
	const half = float32(math.Sqrt2 / 2)
	wl = make([]float32, 0, channels)
	wr = make([]float32, 0, channels)
	for bit := uint(0); bit < 18 && len(wl) < channels; bit++ {
		if mask&(1<<bit) == 0 {
			continue
		}
		var l, r float32
		switch bit {
		case 0: // FL
			l = 1
		case 1: // FR
			r = 1
		case 2, 8, 11, 16, 17: // FC, BC, TC, TFC, TBC
			l, r = half, half
		case 3: // LFE
			l, r = 0, 0
		case 4, 6, 9, 12, 14: // BL, FLC, SL, TFL, TBL
			l = half
		case 5, 7, 10, 13, 15: // BR, FRC, SR, TFR, TBR
			r = half
		default:
			l, r = half, half
		}
		wl = append(wl, l)
		wr = append(wr, r)
	}
	for len(wl) < channels {
		wl = append(wl, half)
		wr = append(wr, half)
	}
	return wl, wr
}

// foldPCM folds a multichannel decoder down to interleaved stereo.
type foldPCM struct {
	src  pcmDecoder
	inCh int
	wl   []float32
	wr   []float32
	buf  []float32
	rem  []float32
}

func newFoldPCM(src pcmDecoder, mask uint32) *foldPCM {
	inCh := src.Channels()
	wl, wr := foldWeights(inCh, mask)
	return &foldPCM{src: src, inCh: inCh, wl: wl, wr: wr}
}

func (f *foldPCM) SampleRate() int                    { return f.src.SampleRate() }
func (f *foldPCM) Channels() int                      { return 2 }
func (f *foldPCM) ChannelMask() uint32                { return 0x3 }
func (f *foldPCM) Len() int64                         { return f.src.Len() }
func (f *foldPCM) Close() error                       { return f.src.Close() }
func (f *foldPCM) setReadContext(ctx context.Context) { f.src.setReadContext(ctx) }

func (f *foldPCM) SetPosition(frame int64) error {
	f.rem = f.rem[:0]
	return f.src.SetPosition(frame)
}

func (f *foldPCM) Read(dst []float32) (int, error) {
	framesWanted := len(dst) / 2
	if framesWanted <= 0 || f.inCh <= 0 {
		return 0, nil
	}
	need := framesWanted * f.inCh
	if cap(f.buf) < need {
		f.buf = make([]float32, need)
	}
	buf := f.buf[:need]
	filled := 0
	if len(f.rem) > 0 {
		filled = copy(buf, f.rem)
		f.rem = f.rem[:0]
	}
	var readErr error
	for filled < need {
		n, err := f.src.Read(buf[filled:])
		filled += n
		if err != nil {
			readErr = err
			break
		}
		if n == 0 || filled >= f.inCh {
			break
		}
	}
	frames := filled / f.inCh
	if left := filled - frames*f.inCh; left > 0 {
		f.rem = append(f.rem[:0], buf[frames*f.inCh:filled]...)
	}
	if frames == 0 {
		return 0, readErr
	}
	out := 0
	for i := 0; i < frames; i++ {
		base := i * f.inCh
		var l, r float32
		for c := 0; c < f.inCh; c++ {
			s := buf[base+c]
			l += s * f.wl[c]
			r += s * f.wr[c]
		}
		dst[out] = l
		dst[out+1] = r
		out += 2
	}
	return out, readErr
}

// isEC3Codec reports whether a resolved Apple stream is E-AC-3 (Atmos JOC or
// plain 5.1/7.1), which the Go engine can render itself.
func isEC3Codec(codec string) bool {
	switch strings.ToLower(strings.TrimSpace(codec)) {
	case "ec3", "eac3", "ec-3", "ec3-joc", "eac3-joc", "ec-3-joc", "atmos-ec3", "dolby-atmos":
		return true
	}
	return false
}

func ec3Stream(st *playback.Stream) bool {
	if st == nil {
		return false
	}
	if isEC3Codec(st.Codec) {
		return true
	}
	q := strings.ToLower(strings.TrimSpace(st.Quality))
	return strings.Contains(q, "atmos-ec3") || strings.Contains(q, "atmos-headphones") ||
		strings.Contains(q, "atmos-speakers")
}

func foldIfNeeded(dec pcmDecoder) pcmDecoder {
	if dec.Channels() > 2 {
		return newFoldPCM(dec, dec.ChannelMask())
	}
	return dec
}

// openMP4PCM opens a downloaded MP4 stream and applies the requested render.
// It returns the decoder plus the playback mode actually produced:
// Apple's own binaural/downmix AAC is passed through untouched, while an
// EC-3/JOC stream is rendered by the Go engine (spatial binaural, spatial
// 5.1 folded to stereo, or discrete multichannel up to 8 channels). Spatial
// rendering needs JOC metadata and 48 kHz; when it is unavailable the plain
// E-AC-3 decoder is used and a stereo fold still yields an honest downmix.
func openMP4PCM(dl *player.Download, st *playback.Stream, render pcmRender, srcRender string) (pcmDecoder, string, error) {
	if srcRender != "" {
		ms, err := player.OpenMP4Stream(dl)
		if err != nil {
			return nil, "", err
		}
		return mp4PCM{DecodedStream: ms}, srcRender, nil
	}
	if !ec3Stream(st) {
		ms, err := player.OpenMP4Stream(dl)
		if err != nil {
			return nil, "", err
		}
		return mp4PCM{DecodedStream: ms}, "", nil
	}
	want := render
	if want == pcmRenderDefault {
		want = pcmRenderBinaural
	}
	switch want {
	case pcmRenderBinaural:
		if ms, err := player.OpenSpatialMP4StreamWithOptions(dl, spatial.Binaural, spatial.BinauralOptions{}); err == nil {
			return mp4PCM{DecodedStream: ms}, renderedBinaural, nil
		}
		ms, err := player.OpenMP4Stream(dl)
		if err != nil {
			return nil, "", err
		}
		return foldIfNeeded(mp4PCM{DecodedStream: ms}), renderedDownmix, nil
	case pcmRenderMultichannel:
		if ms, err := player.OpenSpatialMP4StreamWithOptions(dl, spatial.Surround71, spatial.BinauralOptions{}); err == nil {
			dec := mp4PCM{DecodedStream: ms}
			if dec.Channels() > 2 && dec.Channels() <= 8 {
				return dec, renderedMultichannel, nil
			}
			return foldIfNeeded(dec), renderedDownmix, nil
		}
		ms, err := player.OpenMP4Stream(dl)
		if err != nil {
			return nil, "", err
		}
		dec := mp4PCM{DecodedStream: ms}
		if dec.Channels() > 2 && dec.Channels() <= 8 {
			return dec, renderedMultichannel, nil
		}
		return foldIfNeeded(dec), renderedDownmix, nil
	default: // pcmRenderDownmix
		if ms, err := player.OpenSpatialMP4StreamWithOptions(dl, spatial.Surround51, spatial.BinauralOptions{}); err == nil {
			return foldIfNeeded(mp4PCM{DecodedStream: ms}), renderedDownmix, nil
		}
		ms, err := player.OpenMP4Stream(dl)
		if err != nil {
			return nil, "", err
		}
		return foldIfNeeded(mp4PCM{DecodedStream: ms}), renderedDownmix, nil
	}
}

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

func isFlacStream(container, codec string) bool {
	c := strings.ToLower(strings.TrimSpace(container))
	k := strings.ToLower(strings.TrimSpace(codec))
	return c == "flac" || c == "audio/flac" || k == "flac"
}

// openCachedPCM opens a verified cache file as a decoder. It takes ownership
// of f on success and closes it on failure.
func openCachedPCM(f *os.File, meta *pcmCacheMeta, renderHint pcmRender) (pcmDecoder, string, *pcmSource, error) {
	st := meta.stream()
	srcRender := sourceRenderedAs(meta.Codec, meta.Quality)
	if isFlacStream(meta.Type, meta.Codec) {
		src := openCachedPcmSource(f, meta.Size)
		reader := &pcmSourceReader{src: src, ctx: context.Background()}
		fl, err := newFlacPCM(reader)
		if err != nil {
			src.close()
			return nil, "", nil, err
		}
		return fl, srcRender, src, nil
	}
	dl, err := player.CachedFile(f)
	if err != nil {
		_ = f.Close()
		return nil, "", nil, err
	}
	dec, rendered, oerr := openMP4PCM(dl, st, renderHint, srcRender)
	if oerr != nil {
		dl.Close()
		return nil, "", nil, oerr
	}
	return dec, rendered, nil, nil
}

// registerPCM builds the pcmInfo envelope and installs the handle.
func (c *Core) registerPCM(id, q string, policy playback.QualityPolicy, st *playback.Stream, dec pcmDecoder, renderedAs string, cancel context.CancelFunc, src *pcmSource) *Result {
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
		RenderedAs:       renderedAs,
		ChannelMask:      pcmMask(dec.ChannelMask(), dec.Channels()),
	}
	if info.RequestedQuality == "" {
		info.RequestedQuality = q
	}
	if info.SampleRate <= 0 {
		if cancel != nil {
			cancel()
		}
		_ = dec.Close()
		if src != nil {
			src.close()
		}
		return fail(&Error{Code: CodePlayback, Message: "Could not resolve this song.", Detail: "decoder has no sample rate"})
	}

	c.mu.Lock()
	if c.closed {
		c.mu.Unlock()
		if cancel != nil {
			cancel()
		}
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

// PcmOpenPolicy is PcmOpen under an explicit quality policy JSON document.
func (c *Core) PcmOpenPolicy(accountID, trackID, quality, policyJSON string) *Result {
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

	// A complete cached copy serves offline and skips the resolver and the
	// network entirely. Corrupt entries were already evicted by open.
	if c.pcmCache != nil {
		if f, meta, hit := c.pcmCache.open(key); hit {
			dec, rendered, src, oerr := openCachedPCM(f, meta, renderHint)
			if oerr == nil {
				return c.registerPCM(id, q, policy, meta.stream(), dec, rendered, nil, src)
			}
		}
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

	ctx := accountCtx(accountID)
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
		dec        pcmDecoder
		src        *pcmSource
		renderedAs string
	)
	var keep func(string, int64) (string, bool)
	if c.pcmCache != nil && c.pcmCache.canKeep(st.Size) {
		keep = c.pcmCache.keeper(key, newPcmCacheMeta(scope, st, renderHint))
	}
	if isFlacStream(st.Type, st.Codec) {
		dir := filepath.Join(c.rootDir, "cache", "pcm")
		if keep != nil {
			dir = c.pcmCache.dir
		}
		src, err = startPcmSourceKeep(
			dlCtx,
			dir,
			st.URL,
			st.Size,
			st.Headers,
			st.Open,
			cl.HTTPClient(),
			refresh,
			keep,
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
		var part *os.File
		var partKeep func(string, int64) (string, bool)
		if keep != nil {
			part = c.pcmCache.beginPart(st.Size)
			if part != nil {
				partKeep = keep
			}
		}
		dl := player.StartDownload(dlCtx, st.URL, st.Size, part, partKeep, opts)
		var oerr error
		dec, renderedAs, oerr = openMP4PCM(dl, st, renderHint, sourceRenderedAs(st.Codec, st.Quality))
		if oerr != nil {
			cancel()
			dl.Close()
			if cause := dl.Err(); cause != nil {
				oerr = cause
			}
			return fail(oerr)
		}
	}
	return c.registerPCM(id, q, policy, st, dec, renderedAs, cancel, src)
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
