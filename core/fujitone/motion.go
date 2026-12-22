package fujitone

import (
	"context"
	"strings"
	"time"

	"github.com/SyngUp/amcore-hiro-go"
	"github.com/SyngUp/amcore-hiro-go/ampapi"
)

type motionArgs struct {
	AccountID string   `json:"accountId"`
	Kind      string   `json:"kind"`
	ID        string   `json:"id"`
	IDs       []string `json:"ids"`
}

type motionColorsJSON struct {
	BgColor    string `json:"bgColor,omitempty"`
	TextColor1 string `json:"textColor1,omitempty"`
	TextColor2 string `json:"textColor2,omitempty"`
	TextColor3 string `json:"textColor3,omitempty"`
	TextColor4 string `json:"textColor4,omitempty"`
}

type motionItemJSON struct {
	Square       string            `json:"square,omitempty"`
	Tall         string            `json:"tall,omitempty"`
	SquareColors *motionColorsJSON `json:"squareColors,omitempty"`
	TallColors   *motionColorsJSON `json:"tallColors,omitempty"`
}

type motionJSON struct {
	Items map[string]motionItemJSON `json:"items"`
}

func motionColors(c ampapi.ArtworkColors) *motionColorsJSON {
	if c.BgColor == "" && c.TextColor1 == "" && c.TextColor2 == "" &&
		c.TextColor3 == "" && c.TextColor4 == "" {
		return nil
	}
	return &motionColorsJSON{
		BgColor:    c.BgColor,
		TextColor1: c.TextColor1,
		TextColor2: c.TextColor2,
		TextColor3: c.TextColor3,
		TextColor4: c.TextColor4,
	}
}

func toMotionItem(m ampapi.MotionArtwork) motionItemJSON {
	return motionItemJSON{
		Square:       m.Square,
		Tall:         m.Tall,
		SquareColors: motionColors(m.SquareColors),
		TallColors:   motionColors(m.TallColors),
	}
}

// ampStorefront resolves the account's storefront for direct AMP calls.
func (c *Core) ampStorefront(accountID string) (*amcore.Manager, string, error) {
	mgr, err := c.manager()
	if err != nil {
		return nil, "", err
	}
	_, info, err := mgr.Account(strings.TrimSpace(accountID))
	if err != nil {
		return nil, "", err
	}
	sf := strings.ToLower(strings.TrimSpace(info.Region))
	if sf == "" {
		if t, terr := mgr.MediaUserToken(accountCtx(accountID), "", false); terr == nil {
			sf = strings.ToLower(strings.TrimSpace(t.Region))
		}
	}
	if sf == "" {
		return nil, "", &Error{Code: CodeUnavailable, Message: "This item is not available in your storefront."}
	}
	return mgr, sf, nil
}

// motionArtwork resolves Apple's animated cover (HLS master playlists and
// palettes) for catalog songs, albums or playlists. Songs map to their
// album's editorialVideo via ampapi's batch endpoint.
func (c *Core) motionArtwork(a motionArgs) *Result {
	kind := strings.ToLower(strings.TrimSpace(a.Kind))
	ids := make([]string, 0, len(a.IDs)+1)
	if id := strings.TrimSpace(a.ID); id != "" {
		ids = append(ids, id)
	}
	for _, id := range a.IDs {
		if id = strings.TrimSpace(id); id != "" {
			ids = append(ids, id)
		}
	}
	out := motionJSON{Items: map[string]motionItemJSON{}}
	if len(ids) == 0 {
		return ok(out)
	}
	mgr, sf, err := c.ampStorefront(a.AccountID)
	if err != nil {
		return fail(err)
	}
	ctx, cancel := context.WithTimeout(accountCtx(a.AccountID), 20*time.Second)
	defer cancel()
	client := mgr.AMPClient()
	switch kind {
	case "album", "albums":
		if len(ids) == 1 {
			m, err := client.MotionArtwork(ctx, sf, ids[0])
			if err != nil {
				if ampapi.IsNotFound(err) {
					return ok(out)
				}
				return fail(err)
			}
			if !m.IsZero() {
				out.Items[ids[0]] = toMotionItem(m)
			}
			return ok(out)
		}
		batch, err := client.MotionArtworkBatch(ctx, sf, "albums", ids)
		if err != nil {
			return fail(err)
		}
		for id, m := range batch {
			if !m.IsZero() {
				out.Items[id] = toMotionItem(m)
			}
		}
	case "playlist", "playlists":
		if len(ids) == 1 {
			m, err := client.PlaylistMotionArtwork(ctx, sf, ids[0])
			if err != nil {
				if ampapi.IsNotFound(err) {
					return ok(out)
				}
				return fail(err)
			}
			if !m.IsZero() {
				out.Items[ids[0]] = toMotionItem(m)
			}
			return ok(out)
		}
		batch, err := client.MotionArtworkBatch(ctx, sf, "playlists", ids)
		if err != nil {
			return fail(err)
		}
		for id, m := range batch {
			if !m.IsZero() {
				out.Items[id] = toMotionItem(m)
			}
		}
	case "song", "songs":
		batch, err := client.MotionArtworkBatch(ctx, sf, "songs", ids)
		if err != nil {
			return fail(err)
		}
		for id, m := range batch {
			if !m.IsZero() {
				out.Items[id] = toMotionItem(m)
			}
		}
	default:
		return fail(&Error{Code: CodeUnknown, Message: "Something went wrong.", Detail: "motion kind " + kind})
	}
	return ok(out)
}
