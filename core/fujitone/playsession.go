package fujitone

import (
	"context"
	"path/filepath"
	"strings"

	"github.com/SyngUp/amcore-hiro-go/amhelper"
	"github.com/SyngUp/amcore-hiro-go/amsdk"
	"github.com/SyngUp/amcore-hiro-go/playback"
)

// playbackSession returns the playback session for accountID whose amhelper
// listens on a real 127.0.0.1 TCP port.
//
// amsdk's own Client resolves through an in-process host whose base URL is
// http://amhelper.internal/<secret>: only Go's own HTTP client (through the
// session transport) can open it. The Android player fetches stream URLs with
// OkHttp, so it needs an address that really exists on loopback. Starting the
// session with amhelper.Start gives exactly that, with the same FairPlay
// resolution and Range handling the SDK would use.
func (c *Core) playbackSession(accountID string) (*amsdk.Session, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err := c.ensureOpenLocked(); err != nil {
		return nil, err
	}
	_, info, err := c.mgr.Account(strings.TrimSpace(accountID))
	if err != nil {
		return nil, err
	}
	if c.sessions == nil {
		c.sessions = make(map[string]*amsdk.Session)
	}
	if s := c.sessions[info.ID]; s != nil {
		if s.Ready() {
			return s, nil
		}
		delete(c.sessions, info.ID)
		_ = s.Close()
	}
	bound, err := c.mgr.BindPlayback(info.ID)
	if err != nil {
		return nil, err
	}
	if c.hints == nil {
		c.hints = playback.NewHintStore()
	}
	cache := filepath.Join(c.rootDir, "cache")
	s, err := amsdk.NewSession(amsdk.SessionConfig{
		Playback: playback.Config{
			Scope:    playback.Scope{AccountID: info.ID, Storefront: info.Region},
			Hints:    c.hints,
			API:      c.mgr.AMPClient(),
			CacheDir: filepath.Join(cache, "playback"),
		},
		Helper: amhelper.Config{
			Engine:  bound,
			Cache:   filepath.Join(cache, "tracks"),
			Covers:  filepath.Join(cache, "covers"),
			Uploads: filepath.Join(cache, "uploads"),
		},
		Start: func(cfg amhelper.Config) (amsdk.Host, error) {
			return amhelper.Start(cfg)
		},
	})
	if err != nil {
		return nil, err
	}
	c.sessions[info.ID] = s
	return s, nil
}

// resolvePlayback resolves trackID on the account's TCP-backed playback
// session.
func (c *Core) resolvePlayback(ctx context.Context, accountID, trackID, quality string) (*playback.Stream, error) {
	s, err := c.playbackSession(accountID)
	if err != nil {
		return nil, err
	}
	return s.Resolve(ctx, streamRequest(trackID, quality))
}
