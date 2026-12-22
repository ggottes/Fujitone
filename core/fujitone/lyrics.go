package fujitone

import (
	"strings"

	"github.com/SyngUp/amcore-hiro-go"
)

type lyricsArgs struct {
	AccountID string `json:"accountId"`
	TrackID   string `json:"trackId"`
	Language  string `json:"language"`
	Script    string `json:"script"`
}

type lyricsJSON struct {
	TTML string `json:"ttml"`
}

// appleLyrics fetches Apple's own TTML lyrics for a catalog song. When the
// first attempt fails (most often an expired media-user-token), it refreshes
// the token once and retries. Third-party mirrors are the caller's fallback.
func (c *Core) appleLyrics(a lyricsArgs) *Result {
	id := strings.TrimSpace(a.TrackID)
	if id == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
	}
	mgr, err := c.manager()
	if err != nil {
		return fail(err)
	}
	ctx := accountCtx(a.AccountID)
	opts := amcore.LyricsOptions{
		Language: strings.TrimSpace(a.Language),
		Script:   strings.TrimSpace(a.Script),
	}
	doc, err := mgr.Lyrics(ctx, id, opts)
	if err != nil {
		if _, terr := mgr.MediaUserToken(ctx, strings.TrimSpace(a.AccountID), true); terr == nil {
			doc, err = mgr.Lyrics(ctx, id, opts)
		}
	}
	if err != nil {
		return fail(err)
	}
	if strings.TrimSpace(doc) == "" {
		return fail(&Error{Code: CodeUnavailable, Message: "Lyrics are not available for this song."})
	}
	return ok(lyricsJSON{TTML: doc})
}
