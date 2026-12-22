package fujitone

import (
	"context"
	"net/url"
	"regexp"
	"strings"

	"github.com/SyngUp/amcore-hiro-go/ampapi/browse"
	"github.com/SyngUp/amcore-hiro-go/amsdk"
)

// pageJSON is the bridge's shape for a browse page (Home, charts, editorial).
type pageJSON struct {
	Kind        string        `json:"kind,omitempty"` // requested page kind: album, playlist, artist, station, curator, room, grouping…
	Title       string        `json:"title,omitempty"`
	Subtitle    string        `json:"subtitle,omitempty"`
	Description string        `json:"description,omitempty"`
	ImageURL    string        `json:"imageUrl,omitempty"`
	WideURL     string        `json:"wideUrl,omitempty"`
	Color       string        `json:"color,omitempty"`
	Sections    []sectionJSON `json:"sections"`
	Next        string        `json:"next,omitempty"`
	Total       int           `json:"total,omitempty"`
	// InLibrary marks an album or playlist page whose item is already saved in
	// the signed-in account's library (and LibraryID its library id, when the
	// page itself is a library page such as l.* / p.*).
	InLibrary bool   `json:"inLibrary,omitempty"`
	LibraryID string `json:"libraryId,omitempty"`
	// Owned says whether the signed-in account made a library playlist (so it
	// can be edited), or false when Apple reports it as a saved playlist. Nil
	// when the page does not answer the question.
	Owned *bool `json:"owned,omitempty"`
}

type sectionJSON struct {
	Kind         string     `json:"kind"` // browse.ShelfStyle: "hero", "portrait", "square", "tracks", "circle", "brick", "list"…
	Title        string     `json:"title,omitempty"`
	Subtitle     string     `json:"subtitle,omitempty"`
	Kicker       string     `json:"kicker,omitempty"`
	MoreURL      string     `json:"moreUrl,omitempty"`
	MoreKind     string     `json:"moreKind,omitempty"` // "See all" target, parsed from the store link
	MoreID       string     `json:"moreId,omitempty"`
	MoreGenreID  string     `json:"moreGenreId,omitempty"`
	MoreResource string     `json:"moreResourceType,omitempty"`
	MoreView     string     `json:"moreView,omitempty"`
	MorePath     string     `json:"morePath,omitempty"`
	Next         string     `json:"next,omitempty"`
	Seed         *itemJSON  `json:"seed,omitempty"` // the primary-content card a recommendation row is built around
	Items        []itemJSON `json:"items"`
}

type itemJSON struct {
	Kind        string   `json:"kind"` // "song", "album", "playlist", "artist", "station", "musicVideo", "link", "curator", "folder"
	ID          string   `json:"id"`
	CatalogID   string   `json:"catalogId,omitempty"`
	LibraryID   string   `json:"libraryId,omitempty"`
	Title       string   `json:"title,omitempty"`
	Subtitle    string   `json:"subtitle,omitempty"`
	Note        string   `json:"note,omitempty"`
	Badge       string   `json:"badge,omitempty"`
	Artist      string   `json:"artist,omitempty"`
	Album       string   `json:"album,omitempty"`
	ArtistID    string   `json:"artistId,omitempty"`
	AlbumID     string   `json:"albumId,omitempty"`
	Artwork     string   `json:"artwork,omitempty"`
	WideArt     string   `json:"wideArtwork,omitempty"`
	TallArt     string   `json:"tallArtwork,omitempty"`
	VideoURL    string   `json:"videoUrl,omitempty"`
	Color       string   `json:"color,omitempty"`
	TextColor   string   `json:"textColor,omitempty"`
	DurationMs  int64    `json:"durationMs,omitempty"`
	Track       int      `json:"track,omitempty"`
	Disc        int      `json:"disc,omitempty"`
	TrackCount  int      `json:"trackCount,omitempty"`
	ReleaseDate string   `json:"releaseDate,omitempty"`
	Genre       string   `json:"genre,omitempty"`
	Explicit    bool     `json:"explicit,omitempty"`
	IsLive      bool     `json:"isLive,omitempty"`
	Popular     bool     `json:"popular,omitempty"`
	Uploaded    bool     `json:"uploaded,omitempty"`
	InLibrary   bool     `json:"inLibrary,omitempty"`
	InFavorites bool     `json:"inFavorites,omitempty"`
	Pinned      bool     `json:"pinned,omitempty"`
	Traits      []string `json:"audioTraits,omitempty"`
	URL         string   `json:"url,omitempty"`
	// For "link" items Apple may point at an internal store target.
	TargetKind     string `json:"targetKind,omitempty"`
	TargetID       string `json:"targetId,omitempty"`
	TargetGenreID  string `json:"targetGenreId,omitempty"`
	TargetResource string `json:"targetResourceType,omitempty"`
	TargetView     string `json:"targetView,omitempty"`
	TargetPath     string `json:"targetPath,omitempty"`
}

func toItem(it browse.Item) itemJSON {
	out := itemJSON{
		Kind:        string(it.Kind),
		ID:          it.ID,
		CatalogID:   it.CatalogID,
		LibraryID:   it.LibraryID,
		Title:       it.Title,
		Subtitle:    it.Subtitle,
		Note:        it.Note,
		Badge:       it.Badge,
		Artist:      it.Artists,
		Album:       it.AlbumName,
		ArtistID:    it.ArtistID,
		AlbumID:     it.AlbumID,
		Artwork:     it.ImageURL,
		WideArt:     it.WideURL,
		TallArt:     it.TallURL,
		VideoURL:    it.VideoURL,
		Color:       it.Colors.BgColor,
		TextColor:   it.Colors.TextColor1,
		DurationMs:  it.DurationMS,
		Track:       it.TrackNumber,
		Disc:        it.DiscNumber,
		TrackCount:  it.TrackCount,
		ReleaseDate: it.ReleaseDate,
		Genre:       it.Genre,
		Explicit:    it.Explicit,
		IsLive:      it.IsLive,
		Popular:     it.Popular,
		Uploaded:    it.Uploaded,
		InLibrary:   it.InLibrary,
		InFavorites: it.InFavorites,
		Traits:      it.AudioTraits,
		URL:         it.URL,
	}
	target := it.Target
	if target == nil && it.Kind == browse.ItemLink && it.URL != "" {
		// Apple's link tiles sometimes carry only a music.apple.com web URL;
		// read the page it names so the app opens it instead of a browser.
		if tgt, ok := appleWebTarget(it.URL); ok {
			target = &tgt
		}
	}
	if target != nil {
		out.TargetKind = string(target.Kind)
		out.TargetID = target.ID
		out.TargetGenreID = target.GenreID
		out.TargetResource = target.ResourceType
		out.TargetView = target.View
		out.TargetPath = target.Path
	}
	if out.Title == "" {
		out.Title = it.AlbumName
	}
	if out.Subtitle == "" {
		out.Subtitle = it.AlbumName
		if out.Subtitle == out.Title {
			out.Subtitle = ""
		}
	}
	return out
}

func toSections(sections []browse.Section) []sectionJSON {
	out := make([]sectionJSON, 0, len(sections))
	for _, s := range sections {
		items := make([]itemJSON, 0, len(s.Items))
		for _, it := range s.Items {
			items = append(items, toItem(it))
		}
		// A paragraph is the one editorial block that carries its words in the
		// subtitle instead of in items, so it stays even with no cards.
		isText := s.Style == browse.ShelfText && strings.TrimSpace(s.Subtitle) != ""
		if len(items) == 0 && !isText {
			continue
		}
		sec := sectionJSON{
			Kind:     string(s.Style),
			Title:    s.Title,
			Subtitle: s.Subtitle,
			Kicker:   s.Kicker,
			MoreURL:  s.MoreURL,
			Next:     s.Next,
			Items:    items,
		}
		if s.MoreTarget != nil {
			sec.MoreKind = string(s.MoreTarget.Kind)
			sec.MoreID = s.MoreTarget.ID
			sec.MoreGenreID = s.MoreTarget.GenreID
			sec.MoreResource = s.MoreTarget.ResourceType
			sec.MoreView = s.MoreTarget.View
			sec.MorePath = s.MoreTarget.Path
		}
		if s.Seed != nil {
			seed := toItem(*s.Seed)
			sec.Seed = &seed
		}
		out = append(out, sec)
	}
	return out
}

var (
	appleAlbumURL    = regexp.MustCompile(`/(?:[a-z]{2}/)?album/(?:[^/]+/)?(\d+)/?$`)
	appleArtistURL   = regexp.MustCompile(`/(?:[a-z]{2}/)?artist/(?:[^/]+/)?(\d+)/?$`)
	applePlaylistURL = regexp.MustCompile(`/(?:[a-z]{2}/)?playlist/(?:[^/]+/)?(pl\.[A-Za-z0-9._-]+)/?$`)
	appleChartsURL   = regexp.MustCompile(`/(?:[a-z]{2}/)?charts/?$`)
)

// appleWebTarget reads the page a music.apple.com link points at (an album,
// artist, playlist or the charts page). Links with no such page stay plain
// web links for the browser.
func appleWebTarget(rawURL string) (browse.StoreTarget, bool) {
	u, err := url.Parse(strings.TrimSpace(rawURL))
	if err != nil || u.Host == "" {
		return browse.StoreTarget{}, false
	}
	host := strings.ToLower(u.Host)
	if host != "music.apple.com" && !strings.HasSuffix(host, ".music.apple.com") {
		return browse.StoreTarget{}, false
	}
	path := u.Path
	if m := applePlaylistURL.FindStringSubmatch(path); m != nil {
		return browse.StoreTarget{Kind: browse.StoreTargetKind("playlist"), ID: m[1]}, true
	}
	if m := appleAlbumURL.FindStringSubmatch(path); m != nil {
		return browse.StoreTarget{Kind: browse.StoreTargetKind("album"), ID: m[1]}, true
	}
	if m := appleArtistURL.FindStringSubmatch(path); m != nil {
		return browse.StoreTarget{Kind: browse.StoreTargetKind("artist"), ID: m[1]}, true
	}
	if appleChartsURL.MatchString(path) {
		return browse.StoreTarget{Kind: browse.TargetCharts}, true
	}
	return browse.StoreTarget{}, false
}

func toPage(p *browse.Page) pageJSON {
	if p == nil {
		return pageJSON{Sections: []sectionJSON{}}
	}
	return pageJSON{
		Title:       p.Title,
		Subtitle:    p.Subtitle,
		Description: p.Description,
		ImageURL:    p.ImageURL,
		WideURL:     p.WideURL,
		Color:       p.Colors.BgColor,
		Sections:    toSections(p.Sections),
		Next:        p.Next,
		Total:       p.Total,
	}
}

// Home returns the personalizsed Listen Now browse page for accountID (or the
// default account when empty). Network call: run it off the main thread.
func (c *Core) Home(accountID string) *Result {
	cl, err := c.client()
	if err != nil {
		return fail(err)
	}
	ctx := accountCtx(accountID)
	data, err := cl.Data(ctx)
	if err != nil {
		return fail(err)
	}
	page, err := data.Home(ctx, browse.ListenNowOptions{Language: c.catalogLanguage(accountID)})
	if err != nil {
		return fail(err)
	}
	c.notePageHints(accountID, page)
	return ok(toPage(page))
}

type searchJSON struct {
	Term   string        `json:"term"`
	Groups []searchGroup `json:"groups"`
}

type searchGroup struct {
	Key        string     `json:"key"`
	Name       string     `json:"name,omitempty"`
	Style      string     `json:"style,omitempty"`
	NextOffset int        `json:"nextOffset,omitempty"`
	Items      []itemJSON `json:"items"`
}

// Search runs a catalog search across songs, albums, playlists and artists
// for accountID (default when empty). Network call: run it off the main thread.
func (c *Core) Search(accountID, term string) *Result {
	return c.search(searchArgs{AccountID: accountID, Term: term})
}

type searchArgs struct {
	AccountID string   `json:"accountId"`
	Term      string   `json:"term"`
	Types     []string `json:"types"` // Apple resource types: "songs", "albums", "artists", "playlists", "music-videos"…
	Limit     int      `json:"limit"`
	Offset    int      `json:"offset"`
}

// searchFetch stands in for the catalog search so fixture tests can check how
// Apple's groups become the bridge's rows without a network call.
var searchFetch = func(ctx context.Context, cl *amsdk.Client, term string, opts browse.SearchOptions) (browse.SearchResult, error) {
	data, err := cl.Data(ctx)
	if err != nil {
		return browse.SearchResult{}, err
	}
	return data.Catalog().Search(ctx, term, opts)
}

func (c *Core) search(a searchArgs) *Result {
	term := strings.TrimSpace(a.Term)
	out := searchJSON{Term: term, Groups: []searchGroup{}}
	if term == "" {
		return ok(out)
	}
	cl, err := c.client()
	if err != nil {
		return fail(err)
	}
	ctx := accountCtx(a.AccountID)
	opts := browse.SearchOptions{
		Types:    a.Types,
		Limit:    a.Limit,
		Offset:   a.Offset,
		Language: c.catalogLanguage(a.AccountID),
	}
	res, err := searchFetch(ctx, cl, term, opts)
	if err != nil {
		return fail(err)
	}
	if sf := c.storefrontOf(a.AccountID); sf != "" {
		for _, g := range res.Groups {
			c.noteItemsHints(sf, g.Items)
		}
	}
	out.Term = res.Term
	out.Groups = make([]searchGroup, 0, len(res.Groups))
	for _, g := range res.Groups {
		items := make([]itemJSON, 0, len(g.Items))
		for _, it := range g.Items {
			items = append(items, toItem(it))
		}
		out.Groups = append(out.Groups, searchGroup{
			Key:        g.Key,
			Name:       g.Name,
			Style:      string(g.Style),
			NextOffset: g.NextOffset,
			Items:      items,
		})
	}
	return ok(out)
}

// songJSON is the bridge's shape for one playable song reference.
type songJSON struct {
	ID            string   `json:"id"`
	LibraryID     string   `json:"libraryId,omitempty"`
	Title         string   `json:"title"`
	Artist        string   `json:"artist"`
	Album         string   `json:"album,omitempty"`
	Artwork       string   `json:"artwork,omitempty"`
	DurationMs    int64    `json:"durationMs"`
	Uploaded      bool     `json:"uploaded,omitempty"`
	Traits        []string `json:"audioTraits,omitempty"`
	FeedbackToken string   `json:"feedbackToken,omitempty"`
}

func toSong(s amsdk.Song) songJSON {
	token := s.CatalogID
	if token == "" {
		token = s.LibraryID
	}
	return songJSON{
		ID:            s.CatalogID,
		LibraryID:     s.LibraryID,
		Title:         s.Title,
		Artist:        s.ArtistName,
		Album:         s.AlbumName,
		Artwork:       s.ArtworkURL,
		DurationMs:    s.Duration.Milliseconds(),
		Uploaded:      s.Uploaded,
		Traits:        s.Hints.Traits,
		FeedbackToken: token,
	}
}
