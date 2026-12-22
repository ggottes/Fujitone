package fujitone

import (
	"context"
	"strings"

	"github.com/SyngUp/amcore-hiro-go/amsdk"
)

// stationNextFetch asks Apple for the next tracks of a station. It is a
// variable so tests can stand in for the network.
var stationNextFetch = func(c *Core, accountID, stationID string, limit int) ([]amsdk.Song, error) {
	cl, err := c.client()
	if err != nil {
		return nil, err
	}
	ctx := accountCtx(accountID)
	data, err := cl.Data(ctx)
	if err != nil {
		return nil, err
	}
	return data.NextSongs(ctx, stationID, limit)
}

// stationNext returns the next tracks a station would play. A station card in
// the app starts playing straight from this batch and asks again whenever its
// queue runs low, the way Apple's own station plays on without end.
func (c *Core) stationNext(accountID, stationID string, limit int) *Result {
	stationID = strings.TrimSpace(stationID)
	if stationID == "" {
		return fail(&Error{Code: CodeUnknown, Message: "This station is not available.", Detail: "stationNext: empty station id"})
	}
	if limit <= 0 {
		limit = 25
	}
	if limit > 100 {
		limit = 100
	}
	songs, err := stationNextFetch(c, accountID, stationID, limit)
	if err != nil {
		return fail(err)
	}
	c.noteSongsHints(accountID, songs)
	out := recentJSON{Songs: make([]songJSON, 0, len(songs))}
	for _, s := range songs {
		out.Songs = append(out.Songs, toSong(s))
	}
	return ok(out)
}

// stationJSON is one station in the "personalStations" reply.
type stationJSON struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Subtitle    string `json:"subtitle,omitempty"`
	Description string `json:"description,omitempty"`
	ArtworkURL  string `json:"artworkUrl,omitempty"`
	WideURL     string `json:"wideUrl,omitempty"`
	Format      string `json:"format,omitempty"`
	Live        bool   `json:"live,omitempty"`
}

type stationsJSON struct {
	Stations []stationJSON `json:"stations"`
}

// personalStations returns the signed-in account's own stations ("Your
// Station" / "Mertcan's Station"). A handful of accounts list none under
// Apple's personal filter while their recently played station is still there,
// so that is the fallback. An empty list is a normal answer, not an error.
func (c *Core) personalStations(accountID string) *Result {
	store, tok, sf, err := c.libraryStore(accountID)
	if err != nil {
		return fail(err)
	}
	stations, err := callPersonalStations(accountCtx(accountID), store, sf, tok)
	if err != nil {
		return fail(err)
	}
	return ok(stationsJSON{Stations: stations})
}

// callPersonalStations maps Apple's station resources to the bridge's shape,
// falling back to the account's recent radio stations when the personal
// listing is empty or refused.
func callPersonalStations(ctx context.Context, store libraryAPI, sf, tok string) ([]stationJSON, error) {
	list, err := store.PersonalStations(ctx, sf, tok)
	if err != nil || len(list) == 0 {
		recent, rerr := store.RecentRadioStations(ctx, tok, 10)
		if rerr == nil && len(recent) > 0 {
			list, err = recent, nil
		}
	}
	if err != nil {
		return nil, err
	}
	out := make([]stationJSON, 0, len(list))
	seen := make(map[string]bool, len(list))
	for _, st := range list {
		id := strings.TrimSpace(st.ID)
		if id == "" || seen[id] {
			continue
		}
		seen[id] = true
		out = append(out, stationJSON{
			ID:          id,
			Name:        firstNonBlank(st.Name, st.Subtitle),
			Subtitle:    firstNonBlank(st.Subtitle, st.Format),
			Description: st.Description,
			ArtworkURL:  firstNonBlank(st.ArtworkURL, st.WideURL),
			WideURL:     st.WideURL,
			Format:      st.Format,
			Live:        st.IsLive,
		})
	}
	return out, nil
}
