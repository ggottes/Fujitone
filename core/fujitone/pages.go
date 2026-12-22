package fujitone

import (
	"context"
	"encoding/json"
	"strings"

	"github.com/SyngUp/amcore-hiro-go/ampapi"
	"github.com/SyngUp/amcore-hiro-go/ampapi/browse"
	"github.com/SyngUp/amcore-hiro-go/ampapi/library"
	"github.com/SyngUp/amcore-hiro-go/amsdk"
)

// songItem turns a playable Apple song into the item shape browse pages use.
func songItem(s amsdk.Song) itemJSON {
	id := s.CatalogID
	if id == "" {
		id = s.LibraryID
	}
	return itemJSON{
		Kind:       "song",
		ID:         id,
		CatalogID:  s.CatalogID,
		LibraryID:  s.LibraryID,
		Title:      s.Title,
		Subtitle:   s.ArtistName,
		Artist:     s.ArtistName,
		Album:      s.AlbumName,
		Artwork:    s.ArtworkURL,
		DurationMs: s.Duration.Milliseconds(),
		Uploaded:   s.Uploaded,
		Traits:     s.Hints.Traits,
	}
}

func songsSection(songs []amsdk.Song) sectionJSON {
	items := make([]itemJSON, 0, len(songs))
	for _, s := range songs {
		if s.CatalogID == "" && s.LibraryID == "" {
			continue
		}
		items = append(items, songItem(s))
	}
	return sectionJSON{Kind: "tracks", Items: items}
}

func libraryItem(it library.Item) itemJSON {
	kind := it.Type
	if kind == "" {
		switch {
		case strings.HasPrefix(it.ID, "pl.") || strings.HasPrefix(it.ID, "p."):
			kind = "playlist"
		case strings.HasPrefix(it.ID, "l."):
			kind = "album"
		case strings.HasPrefix(it.ID, "r."):
			kind = "artist"
		default:
			kind = "album"
		}
	}
	// Apple's library "albums" type also covers playlists/artists; the id
	// prefix is the reliable discriminator.
	switch {
	case strings.HasPrefix(it.ID, "pl.") || strings.HasPrefix(it.ID, "p."):
		kind = "playlist"
	case strings.HasPrefix(it.ID, "r."):
		kind = "artist"
	case strings.HasPrefix(it.ID, "l."):
		kind = "album"
	}
	subtitle := it.ArtistName
	if kind == "playlist" {
		subtitle = it.Description
		if subtitle == "" {
			subtitle = it.ArtistName
		}
	}
	art := it.ArtworkURL
	return itemJSON{
		Kind:       kind,
		ID:         it.ID,
		CatalogID:  it.CatalogID,
		LibraryID:  it.ID,
		Title:      it.Name,
		Subtitle:   subtitle,
		Artist:     it.ArtistName,
		Album:      it.AlbumName,
		Artwork:    art,
		WideArt:    art,
		DurationMs: it.DurationMS,
		Track:      it.TrackNumber,
		Disc:       it.DiscNumber,
		Uploaded:   it.Uploaded,
	}
}

// pageRequest is the argument set of the catalogue "page" and "pageMore"
// endpoints: one page kind and id, the See All target's extra parts (view,
// resource type, chart path, genre), the continuation cursor of the next
// slice, and an optional chart limit.
type pageRequest struct {
	AccountID    string `json:"accountId"`
	Kind         string `json:"kind"`
	ID           string `json:"id"`
	View         string `json:"view"`
	ResourceType string `json:"resourceType"`
	GenreID      string `json:"genreId"`
	Path         string `json:"path"`
	Next         string `json:"next"`
	Limit        int    `json:"limit"`
}

// page returns the detail page of one Apple Music item: album, playlist,
// artist, curator, room, grouping, charts, chart, record label, resource view
// or artist view. The reply is a pageJSON.
func (c *Core) page(a pageRequest) *Result {
	a.Kind = strings.ToLower(strings.TrimSpace(a.Kind))
	a.ID = strings.TrimSpace(a.ID)
	a.View = strings.TrimSpace(a.View)
	a.ResourceType = strings.TrimSpace(a.ResourceType)
	a.GenreID = strings.TrimSpace(a.GenreID)
	a.Path = strings.TrimSpace(a.Path)
	a.Next = strings.TrimSpace(a.Next)
	if a.ID == "" && a.Path == "" && a.Next == "" && a.Kind != "charts" {
		return fail(&Error{Code: CodeUnknown, Message: "This page is not available.", Detail: "empty page id"})
	}
	bc, sf, tok, err := c.editorial(a.AccountID)
	if err != nil {
		return fail(err)
	}
	if a.Kind == "station" {
		return c.stationPage(a.AccountID, sf, a.ID)
	}
	return c.pageWithReq(a.AccountID, bc, sf, tok, a)
}

// pageBrowser is the slice of browse.Client the page endpoint calls, kept as
// an interface so the kind dispatch can be tested with fixtures.
type pageBrowser interface {
	RichAlbum(ctx context.Context, storefront, id string, opts browse.DetailOptions) (*browse.RichAlbumPage, error)
	RichPlaylist(ctx context.Context, storefront, id string, opts browse.DetailOptions) (*browse.RichPlaylistPage, error)
	RichArtist(ctx context.Context, storefront, id string, opts browse.DetailOptions) (*browse.RichArtistPage, error)
	Curator(ctx context.Context, storefront, curatorID string, opts browse.EditorialOptions) (*browse.Page, error)
	MultiRoom(ctx context.Context, storefront, multiRoomID string, opts browse.EditorialOptions) (*browse.Page, error)
	Room(ctx context.Context, storefront, roomID string, opts browse.EditorialOptions) (*browse.Page, error)
	RoomNext(ctx context.Context, nextPath string, opts browse.EditorialOptions) (*browse.Page, error)
	Grouping(ctx context.Context, storefront, nameOrID string, opts browse.EditorialOptions) (*browse.Page, error)
	RecommendationSeeAll(ctx context.Context, mediaUserToken, recID string, opts browse.ListenNowOptions) (*browse.Page, error)
	RecordLabel(ctx context.Context, storefront, id string, opts browse.DetailOptions) (*browse.Page, error)
	ResourceView(ctx context.Context, storefront, resourceType, id, view, next string, opts browse.DetailOptions) (*browse.Page, error)
	ArtistView(ctx context.Context, storefront, artistID, view, next string, opts browse.DetailOptions) (*browse.Page, error)
	Charts(ctx context.Context, storefront string, opts browse.ChartsOptions) (*browse.Page, error)
	ChartPage(ctx context.Context, path string, opts browse.ChartsOptions) (*browse.Page, error)
}

func kindPage(page pageJSON, kind string) pageJSON {
	page.Kind = kind
	return page
}

// pageWith fetches one simple page kind (no See All extras, no cursor).
func (c *Core) pageWith(accountID string, bc pageBrowser, sf, tok, kind, id string) *Result {
	return c.pageWithReq(accountID, bc, sf, tok, pageRequest{Kind: kind, ID: id})
}

// pageWithReq is the cached doorway to fetchPage: a fresh cached page answers
// without touching the network, and a failed refresh falls back to the last
// page kept for the same request (stale-while-revalidate).
func (c *Core) pageWithReq(accountID string, bc pageBrowser, sf, tok string, req pageRequest) *Result {
	req.Kind = strings.ToLower(strings.TrimSpace(req.Kind))
	req.ID = strings.TrimSpace(req.ID)
	req.View = strings.TrimSpace(req.View)
	req.ResourceType = strings.TrimSpace(req.ResourceType)
	req.GenreID = strings.TrimSpace(req.GenreID)
	req.Path = strings.TrimSpace(req.Path)
	req.Next = strings.TrimSpace(req.Next)
	key := pageCacheKey(accountID, sf, req.Kind, req.ID, req.View, req.ResourceType, req.GenreID, req.Path, req.Next)
	cached, fresh, hit := c.pages.get(key)
	if hit && fresh {
		return ok(cached)
	}
	res := c.fetchPage(accountID, bc, sf, tok, req)
	if res.OK {
		var page pageJSON
		if err := json.Unmarshal([]byte(res.Data), &page); err == nil {
			c.pages.put(key, page)
		}
		return res
	}
	if hit {
		return ok(cached)
	}
	return res
}

// fetchPage fetches one page kind through bc and shapes it as pageJSON. The
// station kind needs the SDK's service client instead and is handled by
// stationPage.
func (c *Core) fetchPage(accountID string, bc pageBrowser, sf, tok string, req pageRequest) *Result {
	ctx := accountCtx(accountID)
	opts := browse.DetailOptions{MediaUserToken: tok}
	kind, id := req.Kind, req.ID
	switch kind {
	case "album":
		p, err := bc.RichAlbum(ctx, sf, id, opts)
		if err != nil {
			return fail(err)
		}
		c.noteItemsHints(sf, p.Tracks)
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(pageFromRich(p.Album, firstNonBlank(p.Notes, p.Tagline), p.Tracks, p.Sections), kind))
	case "playlist":
		if strings.HasPrefix(id, "p.") {
			return c.libraryPlaylistPage(accountID, id)
		}
		p, err := bc.RichPlaylist(ctx, sf, id, opts)
		if err != nil {
			return fail(err)
		}
		c.noteItemsHints(sf, p.Tracks)
		c.noteSectionsHints(sf, p.Sections)
		sub := p.CuratorName
		if sub == "" {
			sub = p.Playlist.Subtitle
		}
		album := p.Playlist
		album.Subtitle = sub
		return ok(kindPage(pageFromRich(album, p.Description, p.Tracks, p.Sections), kind))
	case "artist":
		p, err := bc.RichArtist(ctx, sf, id, opts)
		if err != nil {
			return fail(err)
		}
		c.noteItemsHints(sf, p.TopSongs)
		c.noteSectionsHints(sf, p.Sections)
		page := kindPage(pageFromRich(p.Artist, p.Bio, p.TopSongs, p.Sections), kind)
		if strings.TrimSpace(page.Subtitle) == "" {
			page.Subtitle = firstNonBlank(p.Artist.Subtitle, p.BornOrFormed, p.Origin)
		}
		// The canvas shelves already carry the artist's albums with their own
		// See All target; only a page without any album shelf gets the
		// synthetic one below.
		if len(p.Albums) > 0 && !hasAlbumShelf(p.Sections) {
			items := make([]itemJSON, 0, len(p.Albums))
			for _, it := range p.Albums {
				items = append(items, toItem(it))
			}
			page.Sections = append(page.Sections, sectionJSON{Kind: "square", Title: "Albums", Items: items})
		}
		return ok(page)
	case "label":
		p, err := bc.RecordLabel(ctx, sf, id, opts)
		if err != nil {
			return fail(err)
		}
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(toPage(p), kind))
	case "view":
		if req.Next == "" && (req.ResourceType == "" || req.View == "") {
			return fail(&Error{Code: CodeUnknown, Message: "This page is not available.", Detail: "view page needs a resource type and view"})
		}
		p, err := bc.ResourceView(ctx, sf, req.ResourceType, id, req.View, req.Next, opts)
		if err != nil {
			return fail(err)
		}
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(toPage(p), kind))
	case "artist-view":
		if req.Next == "" && req.View == "" {
			return fail(&Error{Code: CodeUnknown, Message: "This page is not available.", Detail: "artist view page needs a view"})
		}
		p, err := bc.ArtistView(ctx, sf, id, req.View, req.Next, opts)
		if err != nil {
			return fail(err)
		}
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(toPage(p), kind))
	case "charts":
		genre := firstNonBlank(req.GenreID, id)
		if genre == "34" {
			genre = ""
		}
		p, err := bc.Charts(ctx, sf, browse.ChartsOptions{Genre: genre, Limit: req.Limit, MediaUserToken: tok})
		if err != nil {
			return fail(err)
		}
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(toPage(p), kind))
	case "chart":
		path := firstNonBlank(req.Next, req.Path, id)
		if path == "" {
			return fail(&Error{Code: CodeUnknown, Message: "This page is not available.", Detail: "chart page needs a path"})
		}
		p, err := bc.ChartPage(ctx, path, browse.ChartsOptions{Genre: req.GenreID, Limit: req.Limit, MediaUserToken: tok})
		if err != nil {
			return fail(err)
		}
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(toPage(p), kind))
	case "curator":
		p, err := bc.Curator(ctx, sf, id, browse.EditorialOptions{MediaUserToken: tok})
		if err != nil {
			return fail(err)
		}
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(toPage(p), kind))
	case "multiroom":
		p, err := bc.MultiRoom(ctx, sf, id, browse.EditorialOptions{MediaUserToken: tok})
		if err != nil {
			return fail(err)
		}
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(toPage(p), kind))
	case "room":
		if req.Next != "" {
			p, err := bc.RoomNext(ctx, req.Next, browse.EditorialOptions{MediaUserToken: tok})
			if err != nil {
				return fail(err)
			}
			c.noteSectionsHints(sf, p.Sections)
			return ok(kindPage(toPage(p), kind))
		}
		p, err := bc.Room(ctx, sf, id, browse.EditorialOptions{MediaUserToken: tok})
		if err != nil {
			return fail(err)
		}
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(toPage(p), kind))
	case "grouping":
		p, err := bc.Grouping(ctx, sf, id, browse.EditorialOptions{MediaUserToken: tok})
		if err != nil {
			return fail(err)
		}
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(toPage(p), kind))
	case "recommendation":
		// A Listen Now shelf's "See All": Apple expands one personal
		// recommendation into its full grid.
		if strings.TrimSpace(tok) == "" {
			return fail(&Error{Code: CodeUnknown, Message: "This page is not available.", Detail: "recommendation page needs a signed-in account"})
		}
		p, err := bc.RecommendationSeeAll(ctx, tok, id, browse.ListenNowOptions{})
		if err != nil {
			return fail(err)
		}
		c.noteSectionsHints(sf, p.Sections)
		return ok(kindPage(toPage(p), kind))
	}
	return fail(&Error{Code: CodeUnknown, Message: "This page is not available.", Detail: "page kind " + kind})
}

// hasAlbumShelf reports whether the canvas shelves already list albums.
func hasAlbumShelf(sections []browse.Section) bool {
	for _, sec := range sections {
		for _, it := range sec.Items {
			if it.Kind == browse.ItemAlbum {
				return true
			}
		}
	}
	return false
}

// stationPage serves an Apple Music radio station's page: its artwork and name
// as the header, and the tracks it would play next as one list.
func (c *Core) stationPage(accountID, sf, id string) *Result {
	mgr, err := c.manager()
	if err != nil {
		return fail(err)
	}
	ctx := accountCtx(accountID)
	info, err := mgr.AMPClient().Station(ctx, sf, id)
	if err != nil {
		return fail(err)
	}
	cl, err := c.client()
	if err != nil {
		return fail(err)
	}
	data, err := cl.Data(ctx)
	if err != nil {
		return fail(err)
	}
	songs, _ := data.NextSongs(ctx, id, 50)
	c.noteSongsHints(accountID, songs)
	return ok(stationPageJSON(info, songs))
}

func stationPageJSON(info ampapi.StationInfo, songs []amsdk.Song) pageJSON {
	return pageJSON{
		Kind:     "station",
		Title:    info.Name,
		Subtitle: info.Format,
		ImageURL: info.ArtworkURL,
		WideURL:  info.ArtworkURL,
		Sections: []sectionJSON{songsSection(songs)},
	}
}

func firstNonBlank(values ...string) string {
	for _, v := range values {
		if s := strings.TrimSpace(v); s != "" {
			return s
		}
	}
	return ""
}

func pageFromRich(header browse.Item, description string, tracks []browse.Item, extra []browse.Section) pageJSON {
	page := pageJSON{
		Title:       header.Title,
		Subtitle:    header.Subtitle,
		Description: description,
		ImageURL:    header.ImageURL,
		WideURL:     header.WideURL,
		Color:       header.Colors.BgColor,
	}
	items := make([]itemJSON, 0, len(tracks))
	for _, it := range tracks {
		items = append(items, toItem(it))
	}
	if len(items) > 0 {
		page.Sections = append(page.Sections, sectionJSON{Kind: "tracks", Items: items})
	}
	page.Sections = append(page.Sections, toSections(extra)...)
	return page
}

// libraryPlaylistPage serves a library playlist (p.…): its tracks come from
// the library API, its header from the same item listing.
func (c *Core) libraryPlaylistPage(accountID, id string) *Result {
	cl, err := c.client()
	if err != nil {
		return fail(err)
	}
	ctx := accountCtx(accountID)
	data, err := cl.Data(ctx)
	if err != nil {
		return fail(err)
	}
	songs, err := data.Playlists().Songs(ctx, id)
	if err != nil {
		return fail(err)
	}
	c.noteSongsHints(accountID, songs)
	page := pageJSON{Kind: "playlist", Sections: []sectionJSON{songsSection(songs)}}
	if pg, perr := data.Library().Items(ctx, library.KindPlaylists, library.ItemsOptions{Limit: 100}); perr == nil {
		for _, it := range pg.Items {
			if it.ID == id {
				page.Title = it.Name
				page.Subtitle = it.ArtistName
				page.ImageURL = it.ArtworkURL
				page.WideURL = it.ArtworkURL
				break
			}
		}
	}
	return ok(page)
}

// groupingPage serves the editorial groupings: "music" is New and "radio" is
// Radio in Apple Music's own naming.
func (c *Core) groupingPage(accountID, name string) *Result {
	name = strings.TrimSpace(name)
	if name == "" {
		name = "music"
	}
	bc, sf, tok, err := c.editorial(accountID)
	if err != nil {
		return fail(err)
	}
	// Subscribers get Apple's subscriber tab of the grouping (the full Radio
	// hub, the full New page); signed out it is the public one.
	p, err := bc.Grouping(accountCtx(accountID), sf, name, browse.EditorialOptions{
		Subscriber:     strings.TrimSpace(tok) != "",
		MediaUserToken: tok,
	})
	if err != nil {
		return fail(err)
	}
	c.noteSectionsHints(sf, p.Sections)
	return ok(kindPage(toPage(p), "grouping"))
}

// radioSongs asks the core for a station seeded by one track and returns the
// first batch of songs it will play.
func (c *Core) radioSongs(accountID, seedID string) *Result {
	seedID = strings.TrimSpace(seedID)
	out := recentJSON{Songs: []songJSON{}}
	if seedID == "" {
		return ok(out)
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
	stationID, songs, err := data.Radio(ctx, amsdk.SongFromID(seedID))
	if err != nil {
		return fail(err)
	}
	c.noteSongsHints(accountID, songs)
	_ = stationID
	for _, s := range songs {
		out.Songs = append(out.Songs, toSong(s))
	}
	return ok(out)
}

// rate records a like on a track in the account's Apple Music library.
func (c *Core) rate(accountID, trackID string, on bool) *Result {
	trackID = strings.TrimSpace(trackID)
	if trackID == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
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
	if err := data.Library().SetFavorite(ctx, amsdk.SongFromID(trackID), on); err != nil {
		return fail(err)
	}
	return ok(nil)
}

type libraryJSON struct {
	Liked    []songJSON    `json:"liked"`
	Songs    []songJSON    `json:"songs"`
	Sections []sectionJSON `json:"sections"`
}

// libraryPage returns the signed-in account's library: liked songs, songs,
// and shelves for playlists, albums and artists.
func (c *Core) libraryPage(accountID, kind string) *Result {
	cl, err := c.client()
	if err != nil {
		return fail(err)
	}
	ctx := accountCtx(accountID)
	data, err := cl.Data(ctx)
	if err != nil {
		return fail(err)
	}
	lib := data.Library()
	kind = strings.ToLower(strings.TrimSpace(kind))
	out := libraryJSON{Liked: []songJSON{}, Songs: []songJSON{}, Sections: []sectionJSON{}}
	want := func(k string) bool { return kind == "" || kind == "all" || kind == k }

	if want("songs") {
		if page, err := lib.Items(ctx, library.KindSongs, library.ItemsOptions{FavoritesOnly: true, Limit: 50}); err == nil {
			for _, it := range page.Items {
				out.Liked = append(out.Liked, itemSong(it))
			}
		}
		if songs, err := lib.Songs(ctx, library.ItemsOptions{Limit: 50}); err == nil {
			c.noteSongsHints(accountID, songs)
			for _, s := range songs {
				out.Songs = append(out.Songs, toSong(s))
			}
		}
	}
	if want("playlists") {
		if page, err := lib.Items(ctx, library.KindPlaylists, library.ItemsOptions{Limit: 50}); err == nil {
			items := make([]itemJSON, 0, len(page.Items))
			for _, it := range page.Items {
				items = append(items, libraryItem(it))
			}
			if len(items) > 0 {
				out.Sections = append(out.Sections, sectionJSON{Kind: "square", Title: "Playlists", Items: items})
			}
		}
	}
	if want("albums") {
		if page, err := lib.Items(ctx, library.KindAlbums, library.ItemsOptions{Limit: 50}); err == nil {
			items := make([]itemJSON, 0, len(page.Items))
			for _, it := range page.Items {
				items = append(items, libraryItem(it))
			}
			if len(items) > 0 {
				out.Sections = append(out.Sections, sectionJSON{Kind: "square", Title: "Albums", Items: items})
			}
		}
	}
	if want("artists") {
		if page, err := lib.Items(ctx, library.KindArtists, library.ItemsOptions{Limit: 50}); err == nil {
			items := make([]itemJSON, 0, len(page.Items))
			for _, it := range page.Items {
				items = append(items, libraryItem(it))
			}
			if len(items) > 0 {
				out.Sections = append(out.Sections, sectionJSON{Kind: "circle", Title: "Artists", Items: items})
			}
		}
	}
	return ok(out)
}

func itemSong(it library.Item) songJSON {
	id := it.CatalogID
	if id == "" {
		id = it.ID
	}
	return songJSON{
		ID:         id,
		LibraryID:  it.ID,
		Title:      it.Name,
		Artist:     it.ArtistName,
		Album:      it.AlbumName,
		Artwork:    it.ArtworkURL,
		DurationMs: it.DurationMS,
		Uploaded:   it.Uploaded,
	}
}
