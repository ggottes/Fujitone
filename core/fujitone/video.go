package fujitone

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/SyngUp/amcore-hiro-go/download"
)

const (
	// videoDownloadTimeout bounds one music-video download. A clip is tens of
	// megabytes and may fall back between HLS and Classic, so it gets more room
	// than a catalogue call but still cannot hang a caller forever.
	videoDownloadTimeout = 5 * time.Minute
	// videoWaitTimeout bounds how long a duplicate request waits for another
	// request's in-flight download of the same clip.
	videoWaitTimeout = 6 * time.Minute
)

type musicVideoArgs struct {
	AccountID string `json:"accountId"`
	TrackID   string `json:"trackId"`
	Quality   string `json:"quality"`
}

type musicVideoJSON struct {
	URL    string `json:"url"`
	Title  string `json:"title,omitempty"`
	Bytes  int64  `json:"bytes,omitempty"`
	Cached bool   `json:"cached,omitempty"`
}

type videoJob struct {
	done   chan struct{}
	path   string
	title  string
	bytes  int64
	err    error
	cancel context.CancelFunc
}

// normalizeVideoQuality picks one of the tiers amcore accepts and a filename
// suffix. Unknown values fall back to "best".
func normalizeVideoQuality(q string) string {
	switch strings.ToLower(strings.TrimSpace(q)) {
	case "4k", "2160p":
		return "2160p"
	case "2k", "1440p":
		return "1440p"
	case "1080p", "fhd":
		return "1080p"
	case "720p", "hd":
		return "720p"
	case "480p", "sd":
		return "480p"
	default:
		return "best"
	}
}

func digitID(id string) bool {
	if id == "" {
		return false
	}
	for i := 0; i < len(id); i++ {
		if id[i] < '0' || id[i] > '9' {
			return false
		}
	}
	return true
}

// musicVideo downloads (or reuses) a Faststart MP4 of a catalog music video
// and returns a loopback URL the phone's player can open with byte ranges and
// seeking. The file is cached under cache/videos and reused across calls.
func (c *Core) musicVideo(a musicVideoArgs) *Result {
	id := strings.TrimSpace(a.TrackID)
	if !digitID(id) {
		return fail(&Error{Code: CodeSongID, Message: "This video cannot be played."})
	}
	quality := normalizeVideoQuality(a.Quality)
	path := filepath.Join(c.rootDir, "cache", "videos", id+"-"+quality+".mp4")
	if st, err := os.Stat(path); err == nil && st.Size() > 0 {
		url, uerr := c.serveVideoFile(a.AccountID, id, quality, path)
		if uerr != nil {
			return fail(uerr)
		}
		return ok(musicVideoJSON{URL: url, Bytes: st.Size(), Cached: true})
	}
	key := id + "|" + quality
	c.videoMu.Lock()
	if c.videos == nil {
		c.videos = map[string]*videoJob{}
	}
	job := c.videos[key]
	if job == nil {
		ctx, cancel := context.WithTimeout(context.Background(), videoDownloadTimeout)
		job = &videoJob{done: make(chan struct{}), cancel: cancel}
		c.videos[key] = job
		go c.runVideoDownload(ctx, cancel, key, a.AccountID, id, quality, path, job)
	}
	c.videoMu.Unlock()

	select {
	case <-job.done:
	case <-time.After(videoWaitTimeout):
		return fail(&Error{Code: CodeTimeout, Message: "The request timed out. Check your connection and try again.", Detail: "music video download"})
	}
	if job.err != nil {
		return fail(job.err)
	}
	url, err := c.serveVideoFile(a.AccountID, id, quality, job.path)
	if err != nil {
		return fail(err)
	}
	return ok(musicVideoJSON{URL: url, Title: job.title, Bytes: job.bytes})
}

func (c *Core) runVideoDownload(
	ctx context.Context,
	cancel context.CancelFunc,
	key, accountID, id, quality, path string,
	job *videoJob,
) {
	defer cancel()
	defer func() {
		if rec := recover(); rec != nil {
			job.err = &Error{Code: CodeUnknown, Message: "Could not download this video.", Detail: "panic"}
			if job.path == "" {
				job.path = path
			}
		}
		c.videoMu.Lock()
		if c.videos[key] == job {
			delete(c.videos, key)
		}
		c.videoMu.Unlock()
		close(job.done)
	}()
	mgr, err := c.manager()
	if err != nil {
		job.err = err
		return
	}
	bound, err := mgr.BindPlayback(strings.TrimSpace(accountID))
	if err != nil {
		job.err = err
		return
	}
	res, err := download.MusicVideo(ctx, bound, id, download.MusicVideoOptions{
		VideoQuality: quality,
	}, download.File{
		Path:      path,
		Overwrite: true,
	})
	if err != nil {
		job.err = err
		return
	}
	job.path = path
	job.title = res.Title
	job.bytes = res.Bytes
}

func (c *Core) serveVideoFile(accountID, id, quality, path string) (string, error) {
	b, err := c.streamBridge()
	if err != nil {
		return "", err
	}
	url := b.serveVideo(accountID, id, quality, path)
	if url == "" {
		return "", &Error{Code: CodeClosed, Message: "The player was closed."}
	}
	return url, nil
}

// serveVideo registers a downloaded clip on the loopback bridge and returns
// its URL.
func (b *streamBridge) serveVideo(accountID, trackID, quality, path string) string {
	sum := sha256.Sum256([]byte(b.secret + "\x00video\x00" + accountID + "\x00" + trackID + "\x00" + quality))
	token := hex.EncodeToString(sum[:16])
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.closed {
		return ""
	}
	if b.videos == nil {
		b.videos = map[string]string{}
	}
	b.videos[token] = path
	return b.base + "/video/" + token + ".mp4"
}

func (b *streamBridge) handleVideo(w http.ResponseWriter, r *http.Request) {
	name, ok := strings.CutSuffix(r.PathValue("file"), ".mp4")
	if !ok {
		http.NotFound(w, r)
		return
	}
	b.mu.Lock()
	path := b.videos[name]
	b.mu.Unlock()
	if path == "" {
		http.NotFound(w, r)
		return
	}
	f, err := os.Open(path)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		http.Error(w, "video unavailable", http.StatusBadGateway)
		return
	}
	w.Header().Set("Content-Type", "video/mp4")
	w.Header().Set("Accept-Ranges", "bytes")
	http.ServeContent(w, r, name+".mp4", info.ModTime(), f)
}

// cancelAllVideos aborts in-flight downloads; waiters observe the error.
func (c *Core) cancelAllVideos() {
	c.videoMu.Lock()
	jobs := make([]*videoJob, 0, len(c.videos))
	for _, j := range c.videos {
		jobs = append(jobs, j)
	}
	c.videos = map[string]*videoJob{}
	c.videoMu.Unlock()
	for _, j := range jobs {
		if j.cancel != nil {
			j.cancel()
		}
	}
}
