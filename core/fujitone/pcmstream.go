package fujitone

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/SyngUp/amcore-hiro-go/playback"
	"github.com/SyngUp/amcore-hiro-go/player"
)

// errUnknownStreamSize mirrors the player's FLAC seek guard: a stream without
// a known length cannot answer SeekEnd, and go-flac/pcm degrades to
// forward-only decoding instead of binary-searching to MaxInt64.
var errUnknownStreamSize = errors.New("fujitone: stream size unknown")

// pcmSource is a streaming transfer that backs the FLAC PCM decoder. The
// player package's Download deliberately keeps its byte reader private; this
// is the equivalent seam for core: bytes land in a temp file as they arrive,
// readers block until the bytes they need are in, and an expired URL is
// refreshed once through the session resolver.
type pcmSource struct {
	mu     sync.Mutex
	cond   *sync.Cond
	file   *os.File
	path   string
	n      int64
	size   int64
	done   bool
	err    error
	closed bool
	cancel context.CancelFunc

	url     string
	headers http.Header
	open    playback.OpenStream
	client  *http.Client
	refresh func(context.Context) (*playback.Stream, error)
	// keep runs once the whole stream has landed, after the file is closed
	// and before s.done is set. Returning kept=true moves ownership of the
	// file to the callback (s.path is cleared); false leaves the part for
	// close to remove.
	keep func(part string, n int64) (string, bool)

	wg sync.WaitGroup
}

func startPcmSource(
	parent context.Context,
	dir string,
	url string,
	size int64,
	headers http.Header,
	open playback.OpenStream,
	client *http.Client,
	refresh func(context.Context) (*playback.Stream, error),
) (*pcmSource, error) {
	return startPcmSourceKeep(parent, dir, url, size, headers, open, client, refresh, nil)
}

func startPcmSourceKeep(
	parent context.Context,
	dir string,
	url string,
	size int64,
	headers http.Header,
	open playback.OpenStream,
	client *http.Client,
	refresh func(context.Context) (*playback.Stream, error),
	keep func(part string, n int64) (string, bool),
) (*pcmSource, error) {
	if parent == nil {
		parent = context.Background()
	}
	if dir == "" {
		dir = os.TempDir()
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return nil, err
	}
	f, err := os.CreateTemp(dir, "pcm-*.part")
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithCancel(parent)
	s := &pcmSource{
		file:    f,
		path:    f.Name(),
		size:    size,
		cancel:  cancel,
		url:     url,
		headers: headers.Clone(),
		open:    open,
		client:  client,
		refresh: refresh,
		keep:    keep,
	}
	s.cond = sync.NewCond(&s.mu)
	s.wg.Add(1)
	go func() {
		defer s.wg.Done()
		s.run(ctx)
	}()
	return s, nil
}

func (s *pcmSource) run(ctx context.Context) {
	const retries = 3
	var (
		etag        string
		err         error
		refreshLeft = s.refresh != nil
	)
	buf := make([]byte, 64<<10)
	for attempt := 0; ; attempt++ {
		err = s.transfer(ctx, &etag, buf)
		if err == nil {
			break
		}
		if ctx.Err() != nil {
			err = ctx.Err()
			break
		}
		d := playback.Diagnose(err)
		expired := d.Status == http.StatusUnauthorized || d.Status == http.StatusForbidden ||
			d.Status == http.StatusNotFound || d.Status == http.StatusGone
		refresh := refreshLeft && (expired || (attempt > 0 && d.Status == http.StatusBadGateway))
		retryable := d.Retryable || d.Code == "network" || d.Code == "timeout" ||
			errors.Is(err, io.ErrClosedPipe) || errors.Is(err, io.EOF) || errors.Is(err, io.ErrUnexpectedEOF)
		if !refresh && (!retryable || attempt >= retries) {
			break
		}
		delay := d.RetryAfter
		if backoff := (150 * time.Millisecond) << attempt; backoff > delay {
			delay = backoff
		}
		if delay > 15*time.Second {
			break
		}
		select {
		case <-ctx.Done():
			err = ctx.Err()
		case <-time.After(delay):
		}
		if ctx.Err() != nil {
			err = ctx.Err()
			break
		}
		if refresh {
			st, rerr := s.refresh(ctx)
			if rerr != nil {
				err = rerr
				break
			}
			if st == nil || (st.URL == "" && st.Open == nil) {
				err = player.ErrStreamChanged
				break
			}
			s.mu.Lock()
			s.url = st.URL
			s.headers = st.Headers.Clone()
			s.open = st.Open
			s.mu.Unlock()
			etag = ""
			refreshLeft = false
		}
	}
	s.mu.Lock()
	s.err = playback.RedactURLs(err)
	s.mu.Unlock()
	if err == nil && s.keep != nil {
		s.hand()
	}
	s.mu.Lock()
	s.done = true
	if s.err != nil {
		s.err = playback.RedactURLs(s.err)
	}
	s.cond.Broadcast()
	s.mu.Unlock()
}

// hand closes the part, offers it to keep, and reopens wherever it landed.
// Mirrors player.Download.hand; Windows will not rename an open file, so no
// reader may hold the old handle while keep runs (readAt holds s.mu).
func (s *pcmSource) hand() {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed || s.keep == nil || s.path == "" {
		return
	}
	part := s.path
	// Windows refuses to rename a file that is still open, so the part must
	// be closed before keep runs.
	_ = s.file.Close()
	path, kept := s.keep(part, s.n)
	if path == "" {
		path, kept = part, false
	}
	f, err := os.Open(path)
	if err != nil {
		f, err = os.Open(part)
		if err != nil {
			s.file = nil
			if s.err == nil {
				s.err = err
			}
			return
		}
		kept = false
		path = part
	}
	s.file = f
	if kept {
		s.path = ""
	} else {
		s.path = path
	}
}

// openCachedPcmSource wraps an already-complete cache file as a finished
// source. No goroutine runs and close never removes the cache file.
func openCachedPcmSource(f *os.File, size int64) *pcmSource {
	s := &pcmSource{
		file:   f,
		n:      size,
		size:   size,
		done:   true,
		cancel: func() {},
	}
	s.cond = sync.NewCond(&s.mu)
	return s
}

// wait blocks until the transfer finishes or ctx is cancelled.
func (s *pcmSource) wait(ctx context.Context) error {
	if ctx == nil {
		ctx = context.Background()
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if !s.done && s.err == nil && ctx.Err() == nil {
		stop := context.AfterFunc(ctx, func() {
			s.mu.Lock()
			s.cond.Broadcast()
			s.mu.Unlock()
		})
		for !s.done && s.err == nil && ctx.Err() == nil {
			s.cond.Wait()
		}
		stop()
	}
	if s.err != nil {
		return s.err
	}
	if s.closed {
		return context.Canceled
	}
	if !s.done {
		if err := ctx.Err(); err != nil {
			return err
		}
		return context.Canceled
	}
	return nil
}

func rangeTotal(value string, offset, length int64) (int64, error) {
	value = strings.TrimSpace(value)
	if !strings.HasPrefix(strings.ToLower(value), "bytes ") {
		return 0, errors.New("fujitone: invalid content-range")
	}
	spec := strings.TrimSpace(value[len("bytes "):])
	span, total, ok := strings.Cut(spec, "/")
	if !ok {
		return 0, errors.New("fujitone: invalid content-range")
	}
	startStr, endStr, ok := strings.Cut(span, "-")
	if !ok {
		return 0, errors.New("fujitone: invalid content-range")
	}
	start, err1 := strconv.ParseInt(strings.TrimSpace(startStr), 10, 64)
	end, err2 := strconv.ParseInt(strings.TrimSpace(endStr), 10, 64)
	if err1 != nil || err2 != nil || start != offset || end < start {
		return 0, player.ErrStreamChanged
	}
	if total == "*" {
		return 0, nil
	}
	totalN, err := strconv.ParseInt(strings.TrimSpace(total), 10, 64)
	if err != nil || totalN <= end {
		return 0, player.ErrStreamChanged
	}
	if length > 0 && end-start+1 != length {
		return 0, player.ErrStreamChanged
	}
	return totalN, nil
}

// transfer performs one HTTP transfer, resuming at s.n when possible. The
// writer is the only goroutine appending to the temp file.
func (s *pcmSource) transfer(ctx context.Context, etag *string, buf []byte) error {
	s.mu.Lock()
	offset := s.n
	url := s.url
	open := s.open
	client := s.client
	if client == nil {
		client = http.DefaultClient
	}
	header := s.headers.Clone()
	s.mu.Unlock()

	if header == nil {
		header = make(http.Header)
	}
	if header.Get("User-Agent") == "" {
		header.Set("User-Agent", player.DefaultUserAgent)
	}
	header.Set("Accept-Encoding", "identity")
	header.Del("If-Range")
	if offset > 0 {
		header.Set("Range", "bytes="+strconv.FormatInt(offset, 10)+"-")
		if *etag != "" {
			header.Set("If-Range", *etag)
		}
	} else {
		header.Del("Range")
	}

	var (
		res *http.Response
		err error
	)
	if open != nil {
		res, err = open(ctx, header)
	} else {
		var req *http.Request
		req, err = http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
		if err == nil {
			req.Header = header
			res, err = client.Do(req)
		}
	}
	if err != nil {
		return err
	}
	if res == nil || res.Body == nil {
		return errors.New("fujitone: stream opened without a body")
	}
	defer res.Body.Close()

	var total int64
	switch res.StatusCode {
	case http.StatusOK:
		total = res.ContentLength
		if total > 0 && total < offset {
			return player.ErrStreamChanged
		}
		if offset > 0 {
			if err := s.verifyPrefix(res.Body, offset, buf); err != nil {
				return err
			}
		}
	case http.StatusPartialContent:
		if offset == 0 {
			return player.ErrStreamChanged
		}
		total, err = rangeTotal(res.Header.Get("Content-Range"), offset, res.ContentLength)
		if err != nil {
			return err
		}
	default:
		return playback.HTTPFailure(res)
	}

	if total > 0 {
		s.mu.Lock()
		if s.size > 0 && s.size != total {
			s.mu.Unlock()
			return player.ErrStreamChanged
		}
		if s.size == 0 {
			s.size = total
		}
		s.mu.Unlock()
	}
	validator := res.Header.Get("ETag")
	*etag = ""
	if len(validator) >= 2 && validator[0] == '"' && validator[len(validator)-1] == '"' {
		*etag = validator
	}

	written := offset
	for {
		n, rerr := res.Body.Read(buf)
		if n > 0 {
			if _, werr := s.file.WriteAt(buf[:n], written); werr != nil {
				return werr
			}
			written += int64(n)
			s.mu.Lock()
			s.n = written
			s.cond.Broadcast()
			s.mu.Unlock()
		}
		if rerr != nil {
			if errors.Is(rerr, io.EOF) {
				break
			}
			return rerr
		}
		if n == 0 {
			continue
		}
	}
	s.mu.Lock()
	size := s.size
	s.mu.Unlock()
	if size > 0 && written != size {
		if written < size {
			return io.ErrUnexpectedEOF
		}
		return player.ErrStreamChanged
	}
	return nil
}

func (s *pcmSource) verifyPrefix(body io.Reader, offset int64, buf []byte) error {
	var done int64
	for done < offset {
		want := min(int64(len(buf)), offset-done)
		chunk := buf[:want]
		if _, err := io.ReadFull(body, chunk); err != nil {
			return err
		}
		have := make([]byte, want)
		if _, err := s.file.ReadAt(have, done); err != nil {
			return err
		}
		for i := range chunk {
			if chunk[i] != have[i] {
				return player.ErrStreamChanged
			}
		}
		done += want
	}
	return nil
}

func (s *pcmSource) knownSize() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.size > 0 || s.done
}

func (s *pcmSource) waitRead(ctx context.Context, need int64) error {
	if ctx == nil {
		ctx = context.Background()
	}
	s.mu.Lock()
	if s.n < need && !s.done && !s.closed && ctx.Err() == nil {
		stop := context.AfterFunc(ctx, func() {
			s.mu.Lock()
			s.cond.Broadcast()
			s.mu.Unlock()
		})
		for s.n < need && !s.done && !s.closed && ctx.Err() == nil {
			s.cond.Wait()
		}
		stop()
	}
	var err error
	switch {
	case ctx.Err() != nil:
		err = ctx.Err()
	case s.n >= need:
		err = nil
	case s.closed:
		err = context.Canceled
	case s.done && s.err != nil:
		err = s.err
	case s.done:
		err = io.EOF
	}
	s.mu.Unlock()
	return err
}

func (s *pcmSource) readAt(p []byte, off int64, ctx context.Context) (int, error) {
	if len(p) == 0 {
		return 0, nil
	}
	// Wait for at least one byte at the cursor, then hand back whatever has
	// arrived: a streaming decoder should start with the first frames, not
	// after a whole 64 KiB buffer has been filled.
	if err := s.waitRead(ctx, off+1); err != nil {
		if !errors.Is(err, io.EOF) {
			return 0, err
		}
		// Nothing (more) is coming; the caller sees io.EOF.
		s.mu.Lock()
		avail := s.n - off
		s.mu.Unlock()
		if avail <= 0 {
			return 0, io.EOF
		}
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	avail := s.n - off
	errDone := s.err
	done := s.done
	if avail <= 0 {
		if done && errDone != nil {
			return 0, errDone
		}
		if done {
			return 0, io.EOF
		}
		return 0, context.Canceled
	}
	if s.file == nil {
		if errDone != nil {
			return 0, errDone
		}
		return 0, io.EOF
	}
	n := int(min(int64(len(p)), avail))
	got, rerr := s.file.ReadAt(p[:n], off)
	if got > 0 {
		return got, nil
	}
	if rerr == nil {
		rerr = io.ErrUnexpectedEOF
	}
	return 0, rerr
}

func (s *pcmSource) failure() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.err
}

func (s *pcmSource) close() {
	s.mu.Lock()
	if s.closed {
		s.mu.Unlock()
		s.wg.Wait()
		return
	}
	s.closed = true
	s.cancel()
	s.cond.Broadcast()
	s.mu.Unlock()
	s.wg.Wait()
	s.mu.Lock()
	file := s.file
	path := s.path
	s.mu.Unlock()
	if file != nil {
		_ = file.Close()
	}
	if path != "" {
		_ = os.Remove(path)
	}
}

// pcmSourceReader is the io.ReadSeeker go-flac/pcm consumes. Its position is
// touched by the handle's decoder goroutine only.
type pcmSourceReader struct {
	src *pcmSource
	ctx context.Context
	pos int64
}

func (r *pcmSourceReader) Read(p []byte) (int, error) {
	n, err := r.src.readAt(p, r.pos, r.ctx)
	if n > 0 {
		r.pos += int64(n)
	}
	if n > 0 && err != nil {
		return n, nil
	}
	return n, err
}

func (r *pcmSourceReader) Seek(off int64, whence int) (int64, error) {
	switch whence {
	case io.SeekStart:
	case io.SeekCurrent:
		off += r.pos
	case io.SeekEnd:
		if !r.src.knownSize() {
			return 0, errUnknownStreamSize
		}
		r.src.mu.Lock()
		size := r.src.size
		if r.src.done {
			size = r.src.n
		}
		r.src.mu.Unlock()
		off += size
	default:
		return 0, fmt.Errorf("fujitone: invalid seek whence %d", whence)
	}
	if off < 0 {
		return 0, errors.New("fujitone: seek before start")
	}
	r.pos = off
	return off, nil
}

func (r *pcmSourceReader) setContext(ctx context.Context) { r.ctx = ctx }
