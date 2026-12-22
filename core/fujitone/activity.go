package fujitone

import (
	"context"
	"strings"
	"time"

	"github.com/SyngUp/amcore-hiro-go/activity"
)

type activityContainerArgs struct {
	Kind      string `json:"kind"`
	ID        string `json:"id"`
	CatalogID string `json:"catalogId"`
	Version   string `json:"version"`
}

type activityArgs struct {
	AccountID  string                 `json:"accountId"`
	Action     string                 `json:"action"`
	TrackID    string                 `json:"trackId"`
	DurationMs int64                  `json:"durationMs"`
	PositionMs int64                  `json:"positionMs"`
	FromMs     int64                  `json:"fromMs"`
	WaitMs     int64                  `json:"waitMs"`
	Reason     int                    `json:"reason"`
	Resumed    bool                   `json:"resumed"`
	Autoplay   bool                   `json:"autoplay"`
	Shuffle    bool                   `json:"shuffle"`
	Repeat     int                    `json:"repeat"`
	Container  *activityContainerArgs `json:"container"`
}

type activitySession struct {
	accountID string
	cancel    context.CancelFunc
	reporter  *activity.Reporter
}

func activityKey(accountID string) string {
	if id := strings.TrimSpace(accountID); id != "" {
		return id
	}
	return "_default"
}

func msDuration(ms int64) time.Duration {
	if ms <= 0 {
		return 0
	}
	return time.Duration(ms) * time.Millisecond
}

func (a activityArgs) song() activity.Song {
	container := activity.Container{}
	if a.Container != nil {
		container = activity.Origin{
			Kind:      strings.ToLower(strings.TrimSpace(a.Container.Kind)),
			ID:        strings.TrimSpace(a.Container.ID),
			CatalogID: strings.TrimSpace(a.Container.CatalogID),
			Version:   strings.TrimSpace(a.Container.Version),
		}.Container()
	}
	return activity.Song{
		ID:        strings.TrimSpace(a.TrackID),
		Duration:  msDuration(a.DurationMs),
		Container: container,
		Mode: activity.Mode{
			Autoplay: a.Autoplay,
			Shuffle:  a.Shuffle,
			Repeat:   a.Repeat,
		},
	}
}

// activityOn creates (or replaces) the opt-in play-activity reporter bound to
// one account. Nothing is sent until the listener opts in, and opting out
// cancels the reporter's consent context.
func (c *Core) activityOn(accountID, key string) *Result {
	mgr, err := c.manager()
	if err != nil {
		return fail(err)
	}
	bound, err := mgr.BindPlayback(strings.TrimSpace(accountID))
	if err != nil {
		return fail(err)
	}
	info, err := bound.Info()
	if err != nil {
		return fail(err)
	}
	consent, cancel := context.WithCancel(context.Background())
	rep := bound.Reporter(consent, nil, func(error) {})
	c.actMu.Lock()
	if c.activity == nil {
		c.activity = map[string]*activitySession{}
	}
	if old := c.activity[key]; old != nil {
		old.cancel()
	}
	c.activity[key] = &activitySession{accountID: info.ID, cancel: cancel, reporter: rep}
	c.actMu.Unlock()
	return ok(nil)
}

func (c *Core) cancelActivityKey(key string) {
	c.actMu.Lock()
	sess := c.activity[key]
	if sess != nil {
		delete(c.activity, key)
	}
	c.actMu.Unlock()
	if sess != nil && sess.cancel != nil {
		sess.cancel()
	}
}

// cancelActivityFor drops every reporter bound to the signed-out account.
func (c *Core) cancelActivityFor(accountID string) {
	id := strings.TrimSpace(accountID)
	c.actMu.Lock()
	var victims []*activitySession
	for key, sess := range c.activity {
		if sess.accountID == id {
			victims = append(victims, sess)
			delete(c.activity, key)
		}
	}
	c.actMu.Unlock()
	for _, sess := range victims {
		if sess.cancel != nil {
			sess.cancel()
		}
	}
}

func (c *Core) cancelAllActivity() {
	c.actMu.Lock()
	victims := make([]*activitySession, 0, len(c.activity))
	for key, sess := range c.activity {
		victims = append(victims, sess)
		delete(c.activity, key)
	}
	c.actMu.Unlock()
	for _, sess := range victims {
		if sess.cancel != nil {
			sess.cancel()
		}
	}
}

// activityAction feeds one serialized player event into the account's
// reporter. Any missing reporter or malformed event is a silent no-op: the
// history feature must never get in the way of playback.
func (c *Core) activityAction(a activityArgs) *Result {
	action := strings.ToLower(strings.TrimSpace(a.Action))
	key := activityKey(a.AccountID)
	switch action {
	case "on":
		return c.activityOn(a.AccountID, key)
	case "off":
		c.cancelActivityKey(key)
		return ok(nil)
	}
	c.actMu.Lock()
	sess := c.activity[key]
	c.actMu.Unlock()
	if sess == nil || sess.reporter == nil {
		return ok(nil)
	}
	r := sess.reporter
	song := a.song()
	switch action {
	case "start":
		r.Start(song, msDuration(a.PositionMs), a.Resumed)
	case "resume":
		r.Resume(song, msDuration(a.PositionMs))
	case "pause":
		r.Pause(song.ID, msDuration(a.PositionMs), msDuration(a.DurationMs))
	case "end":
		reason := a.Reason
		if reason == 0 {
			reason = activity.EndOther
		}
		r.End(song.ID, msDuration(a.PositionMs), reason, msDuration(a.DurationMs))
	case "seek":
		r.Seek(song.ID, msDuration(a.FromMs), msDuration(a.PositionMs), msDuration(a.DurationMs))
	case "exit":
		r.Exit(song.ID, msDuration(a.PositionMs), msDuration(a.DurationMs))
	case "reset":
		r.Reset()
	case "noteDuration":
		r.NoteDuration(song.ID, msDuration(a.DurationMs))
	case "flush":
		wait := msDuration(a.WaitMs)
		if wait <= 0 {
			wait = 2 * time.Second
		}
		if wait > 10*time.Second {
			wait = 10 * time.Second
		}
		r.Flush(wait)
	default:
		return fail(&Error{Code: CodeUnknown, Message: "Something went wrong.", Detail: "activity action " + action})
	}
	return ok(nil)
}
