package fujitone

import (
	"context"
	"encoding/json"
	"strings"

	"github.com/SyngUp/amcore-hiro-go/ampapi/browse"
	"github.com/SyngUp/amcore-hiro-go/playback"
)

// Call runs one catalogue endpoint by name. argsJSON is a JSON object holding
// the endpoint's arguments and the reply is the endpoint's JSON document in
// Result.Data. It is the generic doorway for the shared Kotlin catalogue layer
// (CoreBridge); the typed methods such as Home and Search stay for the login
// and playback vertical slice. Endpoints that touch the network run here, so
// callers keep this off the main thread.
//
// Known methods: "home", "search", "searchMore", "searchLanding",
// "searchSuggestions", "recent", "history", "historyRemove", "recentRemove",
// "account", "streamUrl", "lyrics", "motion", "musicVideo", "activity",
// "page", "pageMore", "grouping", "radio", "stationNext", "personalStations",
// "library", "libraryPins", "libraryPin", "librarySave", "songMenu",
// "playlistOwned", "playlist", "rate", "deviceSlots", "removeDeviceSlot".
func (c *Core) Call(method, argsJSON string) *Result {
	method = strings.TrimSpace(method)
	raw := strings.TrimSpace(argsJSON)
	if raw == "" {
		raw = "{}"
	}
	switch method {
	case "home":
		var a struct {
			AccountID string `json:"accountId"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.Home(a.AccountID)
	case "search", "searchMore":
		// "searchMore" is the same dispatch with the page offset filled in
		// for the next slice of a result set.
		var a searchArgs
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.search(a)
	case "searchLanding":
		var a struct {
			AccountID string `json:"accountId"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.searchLanding(a.AccountID)
	case "searchSuggestions":
		var a struct {
			AccountID string `json:"accountId"`
			Term      string `json:"term"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.searchSuggestions(a.AccountID, a.Term)
	case "recent", "history":
		var a struct {
			AccountID string `json:"accountId"`
			Limit     int    `json:"limit"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.recent(a.AccountID, a.Limit)
	case "historyRemove", "recentRemove":
		var a struct {
			AccountID string `json:"accountId"`
			TrackID   string `json:"trackId"`
			ID        string `json:"id"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		id := a.TrackID
		if strings.TrimSpace(id) == "" {
			id = a.ID
		}
		return c.historyRemove(a.AccountID, id)
	case "lyrics":
		var a lyricsArgs
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.appleLyrics(a)
	case "motion":
		var a motionArgs
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.motionArtwork(a)
	case "musicVideo":
		var a musicVideoArgs
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.musicVideo(a)
	case "activity":
		var a activityArgs
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.activityAction(a)
	case "account":
		var a struct {
			AccountID string `json:"accountId"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.catalogAccount(a.AccountID)
	case "streamUrl":
		var a struct {
			AccountID string             `json:"accountId"`
			TrackID   string             `json:"trackId"`
			Quality   string             `json:"quality"`
			Policy    *qualityPolicyJSON `json:"policy"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		var policy playback.QualityPolicy
		if a.Policy != nil {
			var perr error
			policy, perr = a.Policy.toPlayback()
			if perr != nil {
				return fail(perr)
			}
		}
		return c.streamURLPolicy(a.AccountID, a.TrackID, a.Quality, policy)
	case "resolve":
		var a struct {
			AccountID string             `json:"accountId"`
			TrackID   string             `json:"trackId"`
			Quality   string             `json:"quality"`
			Policy    *qualityPolicyJSON `json:"policy"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		var policy playback.QualityPolicy
		if a.Policy != nil {
			var perr error
			policy, perr = a.Policy.toPlayback()
			if perr != nil {
				return fail(perr)
			}
		}
		return c.resolvePolicyArgs(a.AccountID, a.TrackID, a.Quality, policy)
	case "page", "pageMore":
		// "pageMore" is the same dispatch with the continuation cursor (Next)
		// filled in; both share one cached entry per distinct request.
		var a pageRequest
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.page(a)
	case "grouping":
		var a struct {
			AccountID string `json:"accountId"`
			Name      string `json:"name"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.groupingPage(a.AccountID, a.Name)
	case "radio":
		var a struct {
			AccountID string `json:"accountId"`
			SeedID    string `json:"seedId"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.radioSongs(a.AccountID, a.SeedID)
	case "stationNext":
		var a struct {
			AccountID string `json:"accountId"`
			StationID string `json:"stationId"`
			Limit     int    `json:"limit"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.stationNext(a.AccountID, a.StationID, a.Limit)
	case "personalStations":
		var a struct {
			AccountID string `json:"accountId"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.personalStations(a.AccountID)
	case "library":
		var a libraryRequest
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.libraryPage(a)
	case "libraryPins":
		var a struct {
			AccountID string `json:"accountId"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.libraryPins(a.AccountID)
	case "libraryPin":
		var a struct {
			AccountID string `json:"accountId"`
			ID        string `json:"id"`
			On        bool   `json:"on"`
			After     string `json:"after"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.libraryPin(a.AccountID, a.ID, a.On, a.After)
	case "librarySave":
		var a struct {
			AccountID string `json:"accountId"`
			Kind      string `json:"kind"`
			ID        string `json:"id"`
			On        bool   `json:"on"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.librarySave(a.AccountID, a.Kind, a.ID, a.On)
	case "songMenu":
		var a struct {
			AccountID string `json:"accountId"`
			TrackID   string `json:"trackId"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.songMenu(a.AccountID, a.TrackID)
	case "playlistOwned":
		var a struct {
			AccountID string `json:"accountId"`
			ID        string `json:"id"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.playlistOwned(a.AccountID, a.ID)
	case "playlist":
		var a libraryPlaylistRequest
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.playlistOp(a)
	case "rate":
		var a struct {
			AccountID string `json:"accountId"`
			TrackID   string `json:"trackId"`
			On        bool   `json:"on"`
			Status    string `json:"status"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.rate(a.AccountID, a.TrackID, a.Status, a.On)
	case "deviceSlots":
		var a struct {
			AccountID string `json:"accountId"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.deviceSlots(a.AccountID)
	case "removeDeviceSlot":
		var a struct {
			AccountID string `json:"accountId"`
			GUID      string `json:"guid"`
		}
		if err := decodeArgs(raw, &a); err != nil {
			return fail(err)
		}
		return c.removeDeviceSlot(a.AccountID, a.GUID)
	}
	return fail(&Error{Code: CodeUnknown, Message: "This page is not available.", Detail: "catalog method " + method})
}

func decodeArgs(raw string, dst any) error {
	if err := json.Unmarshal([]byte(raw), dst); err != nil {
		return &Error{Code: CodeUnknown, Message: "Something went wrong.", Detail: "catalog arguments: " + err.Error()}
	}
	return nil
}

type suggestionsJSON struct {
	Suggestions []string `json:"suggestions"`
}

// searchSuggestions asks Apple's catalogue for search autocomplete terms. It
// goes through the browse client because the SDK's Data type has no
// suggestion entry point.
func (c *Core) searchSuggestions(accountID, term string) *Result {
	term = strings.TrimSpace(term)
	if term == "" {
		return ok(suggestionsJSON{Suggestions: []string{}})
	}
	bc, sf, tok, err := c.editorial(accountID)
	if err != nil {
		return fail(err)
	}
	list, err := bc.SearchSuggestions(accountCtx(accountID), sf, term, browse.SearchOptions{
		MediaUserToken: tok,
		Language:       c.languageForStorefront(sf),
	})
	if err != nil {
		return fail(err)
	}
	if list == nil {
		list = []string{}
	}
	return ok(suggestionsJSON{Suggestions: list})
}

type recentJSON struct {
	Songs []songJSON `json:"songs"`
}

// recent returns the account's recently played songs, newest first.
func (c *Core) recent(accountID string, limit int) *Result {
	if limit <= 0 {
		limit = 30
	}
	if limit > 100 {
		limit = 100
	}
	cl, err := c.client()
	if err != nil {
		return fail(err)
	}
	ctx := accountCtx(accountID)
	data, err := cl.Data(ctx)
	if err != nil {
		return fail(err)
	}
	hidden := c.hiddenHistorySet(accountID)
	fetchLimit := limit
	if len(hidden) > 0 {
		fetchLimit += len(hidden)
	}
	songs, err := data.RecentSongs(ctx, fetchLimit)
	if err != nil {
		return fail(err)
	}
	c.noteSongsHints(accountID, songs)
	out := recentJSON{Songs: make([]songJSON, 0, limit)}
	for _, s := range songs {
		out.Songs = append(out.Songs, toSong(s))
	}
	out.Songs = filterHiddenRecent(out.Songs, hidden)
	if len(out.Songs) > limit {
		out.Songs = out.Songs[:limit]
	}
	return ok(out)
}

type catalogAccountJSON struct {
	ID                 string `json:"id"`
	Name               string `json:"name"`
	DisplayName        string `json:"displayName,omitempty"`
	AvatarURL          string `json:"avatarUrl,omitempty"`
	Region             string `json:"region"`
	Default            bool   `json:"default"`
	SubscriptionActive *bool  `json:"subscriptionActive,omitempty"`
	SubscriptionState  string `json:"subscriptionState,omitempty"`
}

// catalogAccount reports the signed-in account the catalogue calls act as.
func (c *Core) catalogAccount(accountID string) *Result {
	mgr, err := c.manager()
	if err != nil {
		return fail(err)
	}
	_, info, err := mgr.Account(strings.TrimSpace(accountID))
	if err != nil {
		return fail(err)
	}
	profile := c.accountProfileFor(context.Background(), mgr, info.ID, info.ID)
	return ok(catalogAccountJSON{
		ID:                 info.ID,
		Name:               info.Name,
		DisplayName:        profile.Name,
		AvatarURL:          profile.AvatarURL,
		Region:             info.Region,
		Default:            info.Default,
		SubscriptionActive: profile.SubscriptionActive,
		SubscriptionState:  profile.SubscriptionState,
	})
}

// editorial returns a browse client together with the account's storefront and,
// when one can be minted, its media-user-token.
func (c *Core) editorial(accountID string) (*browse.Client, string, string, error) {
	mgr, err := c.manager()
	if err != nil {
		return nil, "", "", err
	}
	_, info, err := mgr.Account(strings.TrimSpace(accountID))
	if err != nil {
		return nil, "", "", err
	}
	sf := strings.ToLower(strings.TrimSpace(info.Region))
	tok := ""
	if t, terr := mgr.MediaUserToken(accountCtx(accountID), "", false); terr == nil {
		tok = t.MusicToken
		if sf == "" {
			sf = strings.ToLower(strings.TrimSpace(t.Region))
		}
	}
	if sf == "" {
		return nil, "", "", &Error{Code: CodeUnavailable, Message: "This item is not available in your storefront."}
	}
	return browse.New(mgr.AMPClient()), sf, tok, nil
}
