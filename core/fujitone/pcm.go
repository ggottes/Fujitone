package fujitone

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	"math"
	"sync"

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
	SoundCheckGainDb float64           `json:"soundCheckGainDb,omitempty"`
	LoudnessLkfs     float64           `json:"loudnessLkfs,omitempty"`
}

// streamURL resolves trackID and returns a playable URL plus format facts for
// the Android player's resolving data source.
func (c *Core) streamURL(accountID, trackID, quality string) *Result {
	id := trimSpace(trackID)
	if id == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
	}
	q := trimSpace(quality)
	st, err := c.resolvePlayback(accountCtx(accountID), accountID, id, q)
	if err != nil {
		return fail(err)
	}
	if st == nil || trimSpace(st.URL) == "" {
		return fail(&Error{Code: CodePlayback, Message: "Could not resolve this song.", Detail: "empty stream"})
	}
	headers := map[string]string{}
	playURL := st.URL
	// Finite songs play through the bridge: it resolves this stream once and
	// serves a progressive M4A with a length and byte ranges, so the player
	// knows the duration and can seek without resolving again. Live radio and
	// anything the bridge cannot spool keeps the helper URL directly.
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
	base := toStreamJSON(st, id, string(playback.KindCatalog), q)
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
		SoundCheckGainDb: base.SoundCheckGainDb,
		LoudnessLkfs:     base.LoudnessLkfs,
	})
}

func streamRequest(trackID, quality string) playback.Request {
	return playback.Request{
		ID:      trackID,
		Kind:    playback.KindCatalog,
		Quality: quality,
		Policy:  playback.QualityPolicy{},
	}
}

// Resolve asks Apple Music for a playable rendition of trackID at quality
// (e.g. "efficient", "high", "lossless", "hires", "atmos-headphones",
// "atmos-speakers"). It returns only metadata; the signed URL never crosses
// the bridge. Network call: run it off the main thread.
func (c *Core) Resolve(accountID, trackID, quality string) *Result {
	id := trimSpace(trackID)
	if id == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
	}
	st, err := c.resolvePlayback(accountCtx(accountID), accountID, id, trimSpace(quality))
	if err != nil {
		return fail(err)
	}
	if st == nil {
		return fail(&Error{Code: CodePlayback, Message: "Could not resolve this song.", Detail: "empty stream"})
	}
	return ok(toStreamJSON(st, id, string(playback.KindCatalog), trimSpace(quality)))
}

// pcmInfo is what the Kotlin AudioTrack writer needs to open a PCM session.
type pcmInfo struct {
	Handle           int    `json:"handle"`
	ID               string `json:"id"`
	Codec            string `json:"codec,omitempty"`
	Container        string `json:"container,omitempty"`
	RequestedQuality string `json:"requestedQuality,omitempty"`
	Quality          string `json:"quality,omitempty"`
	FallbackReason   string `json:"fallbackReason,omitempty"`
	SampleRate       int    `json:"sampleRate"`
	Channels         int    `json:"channels"`
	SourceBitDepth   int    `json:"sourceBitDepth,omitempty"`
	DurationMs       int64  `json:"durationMs,omitempty"`
	Frames           int64  `json:"frames,omitempty"`
	SampleFormat     string `json:"sampleFormat"`
}

type pcmHandle struct {
	mu      sync.Mutex
	dec     *player.DecodedStream
	cancel  context.CancelFunc
	info    pcmInfo
	closed  bool
	eof     bool
	pending error // a read error to report after the samples already handed out
}

var errPcmClosed = &Error{Code: CodeClosed, Message: "The player was closed."}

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
	id := trimSpace(trackID)
	if id == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
	}
	cl, err := c.client()
	if err != nil {
		return fail(err)
	}
	ctx := accountCtx(accountID)
	st, err := c.resolvePlayback(ctx, accountID, id, trimSpace(quality))
	if err != nil {
		return fail(err)
	}
	if st == nil {
		return fail(&Error{Code: CodePlayback, Message: "Could not resolve this song.", Detail: "empty stream"})
	}
	if st.Type == "flac" {
		return fail(&Error{Code: CodePlayback, Message: "This song is not available in a supported format yet.", Detail: "flac stream"})
	}
	// The transfer outlives this call, so give it its own cancellable
	// lifetime tied to the handle.
	dlCtx, cancel := context.WithCancel(context.Background())
	opts := player.DownloadOptions{
		Open:   st.Open,
		Client: cl.HTTPClient(),
		Header: st.Headers,
	}
	dl := player.StartDownload(dlCtx, st.URL, st.Size, nil, nil, opts)
	dec, err := player.OpenMP4Stream(dl)
	if err != nil {
		cancel()
		dl.Close()
		if cause := dl.Err(); cause != nil {
			err = cause
		}
		return fail(err)
	}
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
		DurationMs:       st.Duration.Milliseconds(),
		Frames:           dec.Len(),
		SampleFormat:     "f32le-interleaved",
	}
	if info.RequestedQuality == "" {
		info.RequestedQuality = trimSpace(quality)
	}

	c.mu.Lock()
	if c.closed {
		c.mu.Unlock()
		cancel()
		dec.Close()
		return fail(errPcmClosed)
	}
	if c.pcm == nil {
		c.pcm = make(map[int]*pcmHandle)
	}
	c.nextPcm++
	h := &pcmHandle{dec: dec, cancel: cancel}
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
	h.mu.Lock()
	if h.closed {
		h.mu.Unlock()
		return nil, errPcmClosed
	}
	if h.pending != nil {
		err := h.pending
		h.pending = nil
		h.mu.Unlock()
		return nil, err
	}
	if h.eof {
		h.mu.Unlock()
		return nil, nil
	}
	n, rerr := h.dec.Read(buf)
	if n > 0 && rerr != nil && !errors.Is(rerr, io.EOF) {
		// Deliver what was decoded; the next call reports the failure.
		h.pending = wrapErr(rerr)
	}
	if errors.Is(rerr, io.EOF) {
		h.eof = true
	}
	h.mu.Unlock()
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
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.closed {
		return fail(errPcmClosed)
	}
	if err := h.dec.SetPosition(frame); err != nil {
		return fail(err)
	}
	h.eof = false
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
	h.mu.Lock()
	if !h.closed {
		h.closed = true
	}
	h.mu.Unlock()
	h.cancel()
	_ = h.dec.Close()
	return true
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
