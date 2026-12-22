package fujitone

import (
	"context"
	"errors"
	"net/http"
	"net/url"
	"sort"
	"strconv"
	"strings"

	"github.com/SyngUp/amcore-hiro-go/ampapi"
	"github.com/SyngUp/amcore-hiro-go/ampapi/library"
)

// libraryAPI is the slice of ampapi/library.Client the library endpoints use,
// kept as an interface so the kind dispatch, sorting, filtering and paging can
// be tested with fixtures and no network.
type libraryAPI interface {
	Items(ctx context.Context, mediaUserToken string, kind library.Kind, opts library.ItemsOptions) (library.Page, error)
	RecentlyAdded(ctx context.Context, mediaUserToken string, offset, limit int) (library.Page, error)
	ListPins(ctx context.Context, mediaUserToken string) ([]library.Pin, error)
	AddPin(ctx context.Context, mediaUserToken, libraryID string) error
	RemovePin(ctx context.Context, mediaUserToken, libraryID string) error
	ReorderPin(ctx context.Context, mediaUserToken, libraryID, after string) error
	LibraryArtist(ctx context.Context, mediaUserToken, libraryArtistID string) (library.ArtistDetail, error)
	PlaylistFolders(ctx context.Context, mediaUserToken, folderID string, offset, limit int) (library.Folder, error)
	ResourcePersonalState(ctx context.Context, storefront, mediaUserToken, resourceType, id string) (library.PersonalState, error)
	RemoveLibraryAlbum(ctx context.Context, mediaUserToken, libraryAlbumID string) error
	RemoveLibraryPlaylist(ctx context.Context, mediaUserToken, libraryPlaylistID string) error
	RemoveLibrarySong(ctx context.Context, mediaUserToken, librarySongID string) error
	CreatePlaylist(ctx context.Context, mediaUserToken, name, description string) (library.Item, error)
	RenamePlaylist(ctx context.Context, mediaUserToken, playlistID, name string) error
	DeletePlaylist(ctx context.Context, mediaUserToken, playlistID string) error
	AddPlaylistTracks(ctx context.Context, mediaUserToken, playlistID string, trackIDs []string) error
	RemovePlaylistTracks(ctx context.Context, mediaUserToken, playlistID string, trackIDs []string) error
	ReorderPlaylistTracks(ctx context.Context, mediaUserToken, playlistID string, from, to int) error
	SongRatingsBatch(ctx context.Context, mediaUserToken string, ids []string) (map[string]int, error)
	SetSongRating(ctx context.Context, mediaUserToken, id string, value int, addToLibrary bool) (string, error)
	RemoveSongRating(ctx context.Context, mediaUserToken, id string) error
	AddToLibrary(ctx context.Context, mediaUserToken, resourceType, id string) (string, error)
	PersonalStations(ctx context.Context, storefront, mediaUserToken string) ([]library.Station, error)
	RecentRadioStations(ctx context.Context, mediaUserToken string, limit int) ([]library.Station, error)
}

// libraryJSON is the reply of the "library", "libraryPins" and "library"
// kind-specific calls: one page of items for the requested kind plus, for
// kind "all", the whole Library tab (liked, songs, shelves and pins).
type libraryJSON struct {
	Kind     string        `json:"kind,omitempty"`
	Title    string        `json:"title,omitempty"`
	Subtitle string        `json:"subtitle,omitempty"`
	Artwork  string        `json:"artwork,omitempty"`
	Liked    []songJSON    `json:"liked"`
	Songs    []songJSON    `json:"songs"`
	Sections []sectionJSON `json:"sections"`
	Items    []itemJSON    `json:"items"`
	Pins     []itemJSON    `json:"pins"`
	Total    int           `json:"total"`
	HasMore  bool          `json:"hasMore"`
	// Next is the 0-based offset of the slice after this one, as a decimal
	// string, whenever HasMore is true.
	Next string `json:"next,omitempty"`
}

// libraryRequest is the argument set of the catalogue "library" endpoint.
// Kind is one of all, playlists, albums, artists, songs, recently-added,
// recently-played, pins, genres, compositions; artist (singular, with ID) is
// one library artist's albums.
type libraryRequest struct {
	AccountID string `json:"accountId"`
	Kind      string `json:"kind"`
	ID        string `json:"id"`
	Sort      string `json:"sort"`
	Favorites bool   `json:"favorites"`
	Term      string `json:"term"`
	Offset    int    `json:"offset"`
	Limit     int    `json:"limit"`
}

type librarySaveJSON struct {
	ID string `json:"id,omitempty"`
}

type libraryPinsJSON struct {
	Pins []itemJSON `json:"pins"`
}

const (
	libraryPageSize    = 50
	libraryMaxLimit    = 100
	libraryAllCap      = 1000
	libraryRecentLimit = 25
	libraryArtistKind  = "artist"
)

// normalizeLibraryKind folds the app's spellings into the library kinds.
func normalizeLibraryKind(kind string) string {
	k := strings.ToLower(strings.TrimSpace(kind))
	k = strings.ReplaceAll(k, "_", "-")
	switch k {
	case "", "all", "everything":
		return "all"
	case "playlist", "playlists":
		return "playlists"
	case "album", "albums":
		return "albums"
	case "artists":
		return "artists"
	case "artist", "library-artist":
		return libraryArtistKind
	case "song", "songs", "liked", "liked-songs", "favorites", "favourites":
		return "songs"
	case "recently-added", "recent-added", "recentlyadded", "recent":
		return "recently-added"
	case "recently-played", "recent-played", "recentlyplayed":
		return "recently-played"
	case "pin", "pins":
		return "pins"
	case "genre", "genres":
		return "genres"
	case "composition", "compositions":
		return "compositions"
	}
	return k
}

// librarySortSpec is how one requested sort reaches Apple. Apple's library
// endpoints only accept name, -name, dateAdded and -dateAdded; artist and
// album orderings are sorted locally over the fetched list.
type librarySortSpec struct {
	apple string
	local string // "", "artist" or "album"
	desc  bool
}

func librarySortOf(raw string) librarySortSpec {
	s := strings.ToLower(strings.TrimSpace(raw))
	s = strings.ReplaceAll(s, "_", "")
	s = strings.ReplaceAll(s, "-", "")
	switch s {
	case "", "default", "recent", "recentlyadded", "dateadded", "newest", "newestfirst":
		return librarySortSpec{apple: "-dateAdded"}
	case "oldest", "oldestadded", "dateaddedasc", "recentasc":
		return librarySortSpec{apple: "dateAdded"}
	case "title", "name", "titleasc", "nameasc":
		return librarySortSpec{apple: "name"}
	case "titledesc", "titledescending", "namedesc":
		return librarySortSpec{apple: "-name"}
	case "artist", "artistasc":
		return librarySortSpec{local: "artist"}
	case "artistdesc":
		return librarySortSpec{local: "artist", desc: true}
	case "album", "albumasc":
		return librarySortSpec{local: "album"}
	case "albumdesc":
		return librarySortSpec{local: "album", desc: true}
	}
	return librarySortSpec{apple: "-dateAdded"}
}

// libraryItemKind normalises Apple's library resource types (library-songs,
// albums, library-albums…) and id prefixes to the app's item kinds.
func libraryItemKind(it library.Item) string {
	id := it.ID
	switch {
	case strings.HasPrefix(id, "pl."), strings.HasPrefix(id, "p."):
		return "playlist"
	case strings.HasPrefix(id, "l."):
		return "album"
	case strings.HasPrefix(id, "r."):
		return "artist"
	case strings.HasPrefix(id, "i."):
		return "song"
	}
	switch strings.TrimPrefix(strings.ToLower(it.Type), "library-") {
	case "songs", "song":
		return "song"
	case "albums", "album":
		return "album"
	case "playlists", "playlist":
		return "playlist"
	case "artists", "artist":
		return "artist"
	case "music-videos", "music-video":
		return "video"
	}
	return "album"
}

// libraryItem shapes one library entry for the app. The item's ID is what the
// app opens: the catalog id for albums, artists and songs (the library id
// stays in LibraryID so pins and removals can address it), and the library
// playlist id p.* for playlists so the listener's own order is what opens.
func libraryItem(it library.Item) itemJSON {
	kind := libraryItemKind(it)
	displayID := it.ID
	switch kind {
	case "album", "artist", "song", "video":
		if strings.TrimSpace(it.CatalogID) != "" {
			displayID = it.CatalogID
		}
	}
	subtitle := it.ArtistName
	switch kind {
	case "playlist":
		subtitle = firstNonBlank(it.Description, it.ArtistName)
	case "song", "video":
		subtitle = firstNonBlank(it.ArtistName, it.AlbumName)
	}
	art := it.ArtworkURL
	return itemJSON{
		Kind:        kind,
		ID:          displayID,
		CatalogID:   it.CatalogID,
		LibraryID:   it.ID,
		Title:       it.Name,
		Subtitle:    subtitle,
		Artist:      it.ArtistName,
		Album:       it.AlbumName,
		Artwork:     art,
		WideArt:     art,
		TallArt:     art,
		DurationMs:  it.DurationMS,
		Track:       it.TrackNumber,
		Disc:        it.DiscNumber,
		TrackCount:  it.TrackCount,
		ReleaseDate: it.ReleaseDate,
		Genre:       it.Genre,
		Uploaded:    it.Uploaded,
		InFavorites: false,
		Pinned:      it.PositionUUID != "",
	}
}

func libraryItems(items []library.Item) []itemJSON {
	out := make([]itemJSON, 0, len(items))
	for _, it := range items {
		if it.ID == "" && it.CatalogID == "" {
			continue
		}
		out = append(out, libraryItem(it))
	}
	return out
}

func itemSong(it library.Item) songJSON {
	id := it.CatalogID
	if id == "" {
		id = it.ID
	}
	return songJSON{
		ID:            id,
		LibraryID:     it.ID,
		Title:         it.Name,
		Artist:        it.ArtistName,
		Album:         it.AlbumName,
		Artwork:       it.ArtworkURL,
		DurationMs:    it.DurationMS,
		Uploaded:      it.Uploaded,
		FeedbackToken: id,
	}
}

func pinsJSON(pins []library.Pin) []itemJSON {
	out := make([]itemJSON, 0, len(pins))
	for _, pin := range pins {
		it := libraryItem(pin.Item)
		it.Pinned = true
		if it.LibraryID == "" {
			it.LibraryID = pin.Item.ID
		}
		out = append(out, it)
	}
	return out
}

// librarySortKey: appleSortKey picks the server sort for a kind. Apple ignores
// anything but name on /v1/me/library/artists.
func appleSortKey(kind library.Kind, spec librarySortSpec) string {
	if kind == library.KindArtists {
		return "name"
	}
	if spec.local != "" {
		return "-dateAdded"
	}
	return spec.apple
}

func libraryMatchTerm(it library.Item, term string) bool {
	t := strings.ToLower(strings.TrimSpace(term))
	if t == "" {
		return true
	}
	for _, field := range []string{it.Name, it.ArtistName, it.AlbumName, it.Description, it.Genre} {
		if strings.Contains(strings.ToLower(field), t) {
			return true
		}
	}
	return false
}

func librarySortItems(items []library.Item, spec librarySortSpec) {
	if spec.local == "" {
		return
	}
	key := func(it library.Item) string {
		switch spec.local {
		case "artist":
			return firstNonBlank(it.ArtistName, it.Name)
		case "album":
			return firstNonBlank(it.AlbumName, it.Name)
		}
		return it.Name
	}
	sort.SliceStable(items, func(i, j int) bool {
		a, b := strings.ToLower(key(items[i])), strings.ToLower(key(items[j]))
		if a == b {
			a, b = strings.ToLower(items[i].Name), strings.ToLower(items[j].Name)
		}
		if spec.desc {
			return a > b
		}
		return a < b
	})
}

// libraryFetchAll walks Apple's pages up to libraryAllCap items. It is only
// used when the list has to be filtered or sorted locally (a search term or
// artist/album sort), matching how the desktop reference filters its list.
func libraryFetchAll(ctx context.Context, store libraryAPI, tok string, kind library.Kind, appleSort string, favorites bool) ([]library.Item, error) {
	out := make([]library.Item, 0, libraryMaxLimit)
	for offset := 0; offset < libraryAllCap; offset += libraryMaxLimit {
		page, err := store.Items(ctx, tok, kind, library.ItemsOptions{
			Sort:          appleSort,
			FavoritesOnly: favorites,
			Offset:        offset,
			Limit:         libraryMaxLimit,
		})
		if err != nil {
			return nil, err
		}
		out = append(out, page.Items...)
		if !page.HasMore || len(page.Items) == 0 {
			break
		}
	}
	return out, nil
}

func clampLibraryLimit(limit, fallback int) int {
	if limit <= 0 {
		return fallback
	}
	if limit > libraryMaxLimit {
		return libraryMaxLimit
	}
	return limit
}

func pageNext(offset, returned int, hasMore bool) string {
	if !hasMore {
		return ""
	}
	return strconv.Itoa(offset + returned)
}

// callLibrary serves one "library" request against store. It returns the
// shaped reply and any upstream error.
func callLibrary(accountID string, store libraryAPI, tok string, req libraryRequest) (libraryJSON, error) {
	ctx := accountCtx(accountID)
	kind := normalizeLibraryKind(req.Kind)
	spec := librarySortOf(req.Sort)
	term := strings.TrimSpace(req.Term)
	offset := req.Offset
	if offset < 0 {
		offset = 0
	}
	out := libraryJSON{
		Kind:     kind,
		Liked:    []songJSON{},
		Songs:    []songJSON{},
		Sections: []sectionJSON{},
		Items:    []itemJSON{},
		Pins:     []itemJSON{},
	}

	switch kind {
	case "all":
		// The Library tab in one call: liked songs and the songs list (for
		// ratings), the saved collections as shelves, and the pinned items.
		liked, err := store.Items(ctx, tok, library.KindSongs, library.ItemsOptions{
			Sort:          appleSortKey(library.KindSongs, spec),
			FavoritesOnly: true,
			Limit:         libraryPageSize,
		})
		if err != nil {
			return out, err
		}
		for _, it := range liked.Items {
			out.Liked = append(out.Liked, itemSong(it))
		}
		if len(liked.Items) == libraryPageSize {
			out.Total = liked.Total
		}
		songs, err := store.Items(ctx, tok, library.KindSongs, library.ItemsOptions{
			Sort:  appleSortKey(library.KindSongs, spec),
			Limit: libraryPageSize,
		})
		if err != nil {
			return out, err
		}
		for _, it := range songs.Items {
			out.Songs = append(out.Songs, itemSong(it))
		}
		if recent, rerr := store.RecentlyAdded(ctx, tok, 0, libraryRecentLimit); rerr == nil && len(recent.Items) > 0 {
			out.Sections = append(out.Sections, sectionJSON{
				Kind:  "square",
				Title: "Recently Added",
				Items: libraryItems(recent.Items),
			})
		}
		for _, collection := range []struct {
			kind  library.Kind
			style string
			title string
		}{
			{library.KindPlaylists, "square", "Playlists"},
			{library.KindAlbums, "square", "Albums"},
			{library.KindArtists, "circle", "Artists"},
		} {
			page, perr := store.Items(ctx, tok, collection.kind, library.ItemsOptions{
				Sort:  appleSortKey(collection.kind, spec),
				Limit: libraryPageSize,
			})
			if perr != nil {
				continue
			}
			items := libraryItems(page.Items)
			if len(items) > 0 {
				out.Sections = append(out.Sections, sectionJSON{
					Kind:  collection.style,
					Title: collection.title,
					Items: items,
				})
			}
		}
		if pins, perr := store.ListPins(ctx, tok); perr == nil {
			out.Pins = pinsJSON(pins)
		}
		return out, nil

	case "playlists", "albums", "artists", "songs":
		native := library.Kind(kind)
		favorites := req.Favorites && (native == library.KindAlbums || native == library.KindSongs)
		appleSort := appleSortKey(native, spec)
		var (
			items   []library.Item
			total   int
			hasMore bool
		)
		if spec.local != "" || term != "" {
			all, err := libraryFetchAll(ctx, store, tok, native, appleSort, favorites)
			if err != nil {
				return out, err
			}
			filtered := make([]library.Item, 0, len(all))
			for _, it := range all {
				if libraryMatchTerm(it, term) {
					filtered = append(filtered, it)
				}
			}
			librarySortItems(filtered, spec)
			total = len(filtered)
			start := offset
			if start > len(filtered) {
				start = len(filtered)
			}
			end := start + clampLibraryLimit(req.Limit, libraryPageSize)
			if end > len(filtered) {
				end = len(filtered)
			}
			items = filtered[start:end]
			hasMore = end < len(filtered)
			out.Total = total
			out.HasMore = hasMore
			out.Next = pageNext(start, len(items), hasMore)
			out.Items = libraryItems(items)
			if kind == "songs" {
				for _, it := range items {
					out.Songs = append(out.Songs, itemSong(it))
				}
			}
			return out, nil
		}
		limit := clampLibraryLimit(req.Limit, libraryPageSize)
		page, err := store.Items(ctx, tok, native, library.ItemsOptions{
			Sort:          appleSort,
			FavoritesOnly: favorites,
			Offset:        offset,
			Limit:         limit,
		})
		if err != nil {
			return out, err
		}
		out.Items = libraryItems(page.Items)
		out.Total = page.Total
		out.HasMore = page.HasMore
		out.Next = pageNext(offset, len(page.Items), page.HasMore)
		if kind == "songs" {
			for _, it := range page.Items {
				out.Songs = append(out.Songs, itemSong(it))
			}
		}
		return out, nil

	case "recently-added":
		limit := clampLibraryLimit(req.Limit, libraryRecentLimit)
		page, err := store.RecentlyAdded(ctx, tok, offset, limit)
		if err != nil {
			return out, err
		}
		out.Items = libraryItems(page.Items)
		out.Total = page.Total
		out.HasMore = page.HasMore
		out.Next = pageNext(offset, len(page.Items), page.HasMore)
		return out, nil

	case "pins":
		pins, err := store.ListPins(ctx, tok)
		if err != nil {
			return out, err
		}
		out.Pins = pinsJSON(pins)
		return out, nil

	case libraryArtistKind:
		id := strings.TrimSpace(req.ID)
		if id == "" {
			return out, errors.New("library: library artist id is required")
		}
		detail, err := store.LibraryArtist(ctx, tok, id)
		if err != nil {
			return out, err
		}
		out.Title = detail.Name
		out.Artwork = detail.ArtworkURL
		out.Items = libraryItems(detail.Albums)
		if len(out.Items) > 0 {
			out.Sections = append(out.Sections, sectionJSON{Kind: "square", Title: "Albums", Items: out.Items})
		}
		if strings.TrimSpace(detail.Next) != "" {
			out.HasMore = true
		}
		return out, nil

	case "genres":
		// Apple's library API has no genres endpoint; the genres are the ones
		// carried by the library's albums and songs, most frequent first.
		all, err := libraryFetchAll(ctx, store, tok, library.KindAlbums, "-dateAdded", false)
		if err != nil {
			return out, err
		}
		counts := map[string]int{}
		names := make([]string, 0)
		for _, it := range all {
			g := strings.TrimSpace(it.Genre)
			if g == "" {
				continue
			}
			if counts[g] == 0 {
				names = append(names, g)
			}
			counts[g]++
		}
		sort.SliceStable(names, func(i, j int) bool {
			if counts[names[i]] != counts[names[j]] {
				return counts[names[i]] > counts[names[j]]
			}
			return strings.ToLower(names[i]) < strings.ToLower(names[j])
		})
		for _, g := range names {
			out.Items = append(out.Items, itemJSON{
				Kind:     "genre",
				ID:       "genre:" + g,
				Title:    g,
				Subtitle: strconv.Itoa(counts[g]),
			})
		}
		out.Total = len(out.Items)
		return out, nil

	case "compositions":
		// Apple Music's library API exposes no compositions list, so there is
		// nothing honest to return here. The kind stays a valid, empty answer
		// rather than an error.
		return out, nil
	}
	return out, &Error{Code: CodeUnknown, Message: "This page is not available.", Detail: "library kind " + kind}
}

// libraryStoreClient is the real libraryAPI: ampapi's library client plus the
// one write it does not expose as a method (removing a song from the library).
type libraryStoreClient struct {
	*library.Client
	api *ampapi.Client
}

// RemoveLibrarySong deletes a library song (i.*) via
// DELETE /v1/me/library/songs/{id}; a 404 means it is already gone.
func (c libraryStoreClient) RemoveLibrarySong(ctx context.Context, mediaUserToken, librarySongID string) error {
	id := strings.TrimSpace(librarySongID)
	if id == "" {
		return ampapi.NonRetryableError("library: librarySongID is required")
	}
	err := c.api.DoJSON(ctx, ampapi.RequestOptions{
		Method:         http.MethodDelete,
		PathOrURL:      "/v1/me/library/songs/" + url.PathEscape(id),
		MediaUserToken: mediaUserToken,
	}, nil)
	if err != nil && !ampapi.IsNotFound(err) {
		return err
	}
	return nil
}

// libraryStore settles the signed-in account and its media-user-token and
// returns the library client for it.
func (c *Core) libraryStore(accountID string) (libraryAPI, string, string, error) {
	mgr, err := c.manager()
	if err != nil {
		return nil, "", "", err
	}
	_, info, err := mgr.Account(strings.TrimSpace(accountID))
	if err != nil {
		return nil, "", "", err
	}
	sf := strings.ToLower(strings.TrimSpace(info.Region))
	tok, terr := mgr.MediaUserToken(accountCtx(accountID), "", false)
	if terr != nil {
		return nil, "", "", terr
	}
	if strings.TrimSpace(tok.MusicToken) == "" {
		return nil, "", "", &Error{
			Code:    CodeSessionExpired,
			Message: "Sign in to your Apple Account to see your library.",
			Detail:  "library: media-user-token is required",
		}
	}
	if sf == "" {
		sf = strings.ToLower(strings.TrimSpace(tok.Region))
	}
	amp := mgr.AMPClient()
	return libraryStoreClient{Client: library.New(amp), api: amp}, tok.MusicToken, sf, nil
}

// libraryPage serves the catalogue "library" endpoint: the signed-in account's
// library, one kind at a time or all of it.
func (c *Core) libraryPage(req libraryRequest) *Result {
	if normalizeLibraryKind(req.Kind) == "recently-played" {
		return c.libraryRecentlyPlayed(req.AccountID, req.Limit)
	}
	store, tok, _, err := c.libraryStore(req.AccountID)
	if err != nil {
		return fail(err)
	}
	out, err := callLibrary(req.AccountID, store, tok, req)
	if err != nil {
		return fail(err)
	}
	return ok(out)
}

// libraryRecentlyPlayed answers the "recently-played" kind from the SDK's
// history endpoint (the same one the Recents shelf uses).
func (c *Core) libraryRecentlyPlayed(accountID string, limit int) *Result {
	mgr, err := c.manager()
	if err != nil {
		return fail(err)
	}
	if _, _, err := mgr.Account(strings.TrimSpace(accountID)); err != nil {
		return fail(err)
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
	if limit <= 0 {
		limit = 50
	}
	if limit > libraryMaxLimit {
		limit = libraryMaxLimit
	}
	songs, err := data.RecentSongs(ctx, limit)
	if err != nil {
		return fail(err)
	}
	out := libraryJSON{
		Kind:     "recently-played",
		Liked:    []songJSON{},
		Songs:    make([]songJSON, 0, len(songs)),
		Sections: []sectionJSON{},
		Items:    make([]itemJSON, 0, len(songs)),
		Pins:     []itemJSON{},
	}
	for _, s := range songs {
		out.Songs = append(out.Songs, toSong(s))
		out.Items = append(out.Items, songItem(s))
	}
	return ok(out)
}

// libraryArtistPage serves a library-only artist (r.*) as a normal artist page
// of shelves: the artist's library albums, in one square shelf.
func (c *Core) libraryArtistPage(accountID, id string) *Result {
	store, tok, _, err := c.libraryStore(accountID)
	if err != nil {
		return fail(err)
	}
	detail, err := store.LibraryArtist(accountCtx(accountID), tok, id)
	if err != nil {
		return fail(err)
	}
	items := libraryItems(detail.Albums)
	page := pageJSON{
		Kind:     "artist",
		Title:    detail.Name,
		ImageURL: detail.ArtworkURL,
		WideURL:  detail.ArtworkURL,
		Sections: []sectionJSON{},
	}
	if len(items) > 0 {
		page.Sections = append(page.Sections, sectionJSON{Kind: "square", Title: "Albums", Items: items})
	}
	if strings.TrimSpace(detail.Next) != "" {
		page.Next = detail.Next
	}
	return ok(page)
}

// libraryPins lists the account's pinned library items, in pin order.
func (c *Core) libraryPins(accountID string) *Result {
	store, tok, _, err := c.libraryStore(accountID)
	if err != nil {
		return fail(err)
	}
	pins, err := store.ListPins(accountCtx(accountID), tok)
	if err != nil {
		return fail(err)
	}
	return ok(libraryPinsJSON{Pins: pinsJSON(pins)})
}

// libraryPin pins (on) or unpins library id via Apple's pins endpoint. When
// pinning, after reorders the new pin right after that pinned library id
// (empty after means Apple's default top placement).
func (c *Core) libraryPin(accountID, id string, on bool, after string) *Result {
	id = strings.TrimSpace(id)
	if id == "" {
		return fail(&Error{Code: CodeUnknown, Message: "This item cannot be pinned.", Detail: "pin: empty library id"})
	}
	store, tok, _, err := c.libraryStore(accountID)
	if err != nil {
		return fail(err)
	}
	ctx := accountCtx(accountID)
	if !on {
		if err := store.RemovePin(ctx, tok, id); err != nil {
			return fail(err)
		}
		return ok(nil)
	}
	if err := store.AddPin(ctx, tok, id); err != nil {
		if errors.Is(err, library.ErrPinLimitReached) {
			return fail(&Error{
				Code:    CodePinLimit,
				Message: "You have pinned as many items as Apple Music allows.",
				Detail:  err.Error(),
			})
		}
		return fail(err)
	}
	if after = strings.TrimSpace(after); after != "" {
		if err := store.ReorderPin(ctx, tok, id, after); err != nil {
			return fail(err)
		}
	}
	return ok(nil)
}

// isLibraryResourceID reports whether id is one of Apple's library ids
// (i. songs, l. albums, p. playlists, r. artists).
func isLibraryResourceID(id string) bool {
	return strings.HasPrefix(id, "i.") || strings.HasPrefix(id, "l.") ||
		strings.HasPrefix(id, "p.") || strings.HasPrefix(id, "r.")
}

// librarySave adds a catalog album, playlist, artist or song to the library
// (on) or removes a library album, playlist or song from it. The id may be
// either its catalog id or its library id; removal resolves the library id
// through Apple's personal state when given a catalog id.
func (c *Core) librarySave(accountID, kind, id string, on bool) *Result {
	kind = strings.ToLower(strings.TrimSpace(kind))
	id = strings.TrimSpace(id)
	if id == "" {
		return fail(&Error{Code: CodeUnknown, Message: "This item cannot be changed.", Detail: "library save: empty id"})
	}
	store, tok, sf, err := c.libraryStore(accountID)
	if err != nil {
		return fail(err)
	}
	out, err := callLibrarySave(accountCtx(accountID), store, tok, sf, kind, id, on)
	if err != nil {
		return fail(err)
	}
	return ok(out)
}

// callLibrarySave is librarySave's body against one library client, kept
// separate so fixture tests can drive it without an account.
func callLibrarySave(ctx context.Context, store libraryAPI, tok, sf, kind, id string, on bool) (librarySaveJSON, error) {
	kind = strings.ToLower(strings.TrimSpace(kind))
	id = strings.TrimSpace(id)
	resourceType := ""
	switch kind {
	case "album", "albums":
		resourceType = "albums"
	case "playlist", "playlists":
		resourceType = "playlists"
	case "artist", "artists":
		resourceType = "artists"
	case "song", "songs":
		resourceType = "songs"
	default:
		return librarySaveJSON{}, &Error{Code: CodeUnknown, Message: "This item cannot be changed.", Detail: "library save kind " + kind}
	}
	if on {
		if isLibraryResourceID(id) {
			// Already a library resource (the playlist p.* the app opened).
			return librarySaveJSON{ID: id}, nil
		}
		libID, err := store.AddToLibrary(ctx, tok, resourceType, id)
		if err != nil {
			return librarySaveJSON{}, err
		}
		return librarySaveJSON{ID: libID}, nil
	}
	if resourceType == "artists" {
		return librarySaveJSON{}, &Error{
			Code:    CodeUnknown,
			Message: "Artists can't be removed from your library.",
			Detail:  "library save: removing artists is not supported",
		}
	}
	if !isLibraryResourceID(id) {
		local := sf
		if local == "" {
			local = "us"
		}
		if state, serr := store.ResourcePersonalState(ctx, local, tok, resourceType, id); serr == nil && state.LibraryID != "" {
			id = state.LibraryID
		}
	}
	switch resourceType {
	case "albums":
		if err := store.RemoveLibraryAlbum(ctx, tok, id); err != nil {
			if errors.Is(err, library.ErrContainsUploadedTracks) {
				return librarySaveJSON{}, &Error{
					Code:    CodeUnknown,
					Message: "This album has uploaded tracks that can't be restored once removed.",
					Detail:  err.Error(),
				}
			}
			return librarySaveJSON{}, err
		}
	case "playlists":
		if err := store.RemoveLibraryPlaylist(ctx, tok, id); err != nil {
			if errors.Is(err, library.ErrCannotUnfavoriteEditablePlaylist) {
				return librarySaveJSON{}, &Error{
					Code:    CodeUnknown,
					Message: "Delete this playlist instead of removing it.",
					Detail:  err.Error(),
				}
			}
			return librarySaveJSON{}, err
		}
	case "songs":
		if err := store.RemoveLibrarySong(ctx, tok, id); err != nil {
			return librarySaveJSON{}, err
		}
	}
	return librarySaveJSON{ID: id}, nil
}

// songMenuJSON is the reply of "songMenu": the track's rating and library
// membership, plus the ids the app uses to change them.
type songMenuJSON struct {
	// LikeStatus is Apple's song rating: 1 loved, -1 disliked, 0 unrated.
	LikeStatus             int    `json:"likeStatus"`
	InLibrary              bool   `json:"inLibrary"`
	AddToLibraryToken      string `json:"addToLibraryToken,omitempty"`
	RemoveFromLibraryToken string `json:"removeFromLibraryToken,omitempty"`
}

// songMenu reports the account state behind an opening track menu: its rating
// and whether it is in the library, with the library id a removal uses.
func (c *Core) songMenu(accountID, trackID string) *Result {
	trackID = strings.TrimSpace(trackID)
	if trackID == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
	}
	store, tok, sf, err := c.libraryStore(accountID)
	if err != nil {
		return fail(err)
	}
	out, err := callSongMenu(accountCtx(accountID), store, tok, sf, trackID)
	if err != nil {
		return fail(err)
	}
	return ok(out)
}

func callSongMenu(ctx context.Context, store libraryAPI, tok, sf, trackID string) (songMenuJSON, error) {
	out := songMenuJSON{}
	ratings, err := store.SongRatingsBatch(ctx, tok, []string{trackID})
	if err != nil {
		return out, err
	}
	out.LikeStatus = ratings[trackID]
	libraryID := ""
	if ampapi.IsLibrarySongID(trackID) || strings.HasPrefix(trackID, "i.") {
		out.InLibrary = true
		libraryID = trackID
	} else {
		local := sf
		if local == "" {
			local = "us"
		}
		state, serr := store.ResourcePersonalState(ctx, local, tok, "songs", trackID)
		if serr != nil {
			return out, serr
		}
		out.InLibrary = state.InLibrary
		libraryID = state.LibraryID
	}
	if out.InLibrary && libraryID != "" {
		out.RemoveFromLibraryToken = libraryID
	}
	if !out.InLibrary {
		out.AddToLibraryToken = trackID
	}
	return out, nil
}

// playlistOwnedJSON is the reply of "playlistOwned": whether the account made
// the library playlist (so it can be renamed, reordered and deleted).
type playlistOwnedJSON struct {
	Owned bool `json:"owned"`
}

// playlistOwned reports whether the library playlist p.* is one the account
// made. Catalog playlists are never editable.
func (c *Core) playlistOwned(accountID, id string) *Result {
	id = strings.TrimSpace(id)
	if !strings.HasPrefix(id, "p.") {
		return ok(playlistOwnedJSON{Owned: false})
	}
	store, tok, _, err := c.libraryStore(accountID)
	if err != nil {
		return fail(err)
	}
	owned, err := callPlaylistOwned(accountCtx(accountID), store, tok, id)
	if err != nil {
		return fail(err)
	}
	return ok(playlistOwnedJSON{Owned: owned})
}

func callPlaylistOwned(ctx context.Context, store libraryAPI, tok, id string) (bool, error) {
	if !strings.HasPrefix(id, "p.") {
		return false, nil
	}
	for offset := 0; offset < libraryAllCap; offset += libraryMaxLimit {
		page, err := store.Items(ctx, tok, library.KindPlaylists, library.ItemsOptions{Offset: offset, Limit: libraryMaxLimit})
		if err != nil {
			return false, err
		}
		for _, it := range page.Items {
			if it.ID == id {
				return it.CanEdit, nil
			}
		}
		if !page.HasMore || len(page.Items) == 0 {
			break
		}
	}
	return false, nil
}

// libraryPlaylistRequest is the argument set of the "playlist" endpoint: one
// library playlist write (create, rename, delete, addTracks, removeTracks,
// reorder).
type libraryPlaylistRequest struct {
	AccountID string   `json:"accountId"`
	Op        string   `json:"op"`
	ID        string   `json:"id"`
	Title     string   `json:"title"`
	TrackIDs  []string `json:"trackIds"`
	// Current and Target are the playlist's entry ids before and after a
	// reorder, in playing order.
	Current []string `json:"current"`
	Target  []string `json:"target"`
}

// playlistOp runs one library playlist write.
func (c *Core) playlistOp(req libraryPlaylistRequest) *Result {
	store, tok, _, err := c.libraryStore(req.AccountID)
	if err != nil {
		return fail(err)
	}
	out, err := runPlaylistOp(accountCtx(req.AccountID), store, tok, req)
	if err != nil {
		return fail(err)
	}
	return ok(out)
}

func runPlaylistOp(ctx context.Context, store libraryAPI, tok string, req libraryPlaylistRequest) (any, error) {
	op := strings.ToLower(strings.TrimSpace(req.Op))
	switch op {
	case "create":
		item, err := store.CreatePlaylist(ctx, tok, req.Title, "")
		if err != nil {
			return nil, err
		}
		return librarySaveJSON{ID: item.ID}, nil
	case "rename":
		if err := store.RenamePlaylist(ctx, tok, strings.TrimSpace(req.ID), req.Title); err != nil {
			return nil, err
		}
		return nil, nil
	case "delete":
		if err := store.DeletePlaylist(ctx, tok, strings.TrimSpace(req.ID)); err != nil {
			return nil, err
		}
		return nil, nil
	case "addtracks":
		if err := store.AddPlaylistTracks(ctx, tok, strings.TrimSpace(req.ID), req.TrackIDs); err != nil {
			return nil, err
		}
		return nil, nil
	case "removetracks":
		if err := store.RemovePlaylistTracks(ctx, tok, strings.TrimSpace(req.ID), req.TrackIDs); err != nil {
			return nil, err
		}
		return nil, nil
	case "reorder":
		if err := reorderPlaylistTracks(ctx, store, tok, strings.TrimSpace(req.ID), req.Current, req.Target); err != nil {
			return nil, err
		}
		return nil, nil
	}
	return nil, &Error{Code: CodeUnknown, Message: "This page is not available.", Detail: "playlist op " + op}
}

// reorderPlaylistTracks turns the difference between current and target into
// the fewest move operations Apple's playlist reorder endpoint accepts. Both
// lists name the playlist's audio entries in playing order.
func reorderPlaylistTracks(ctx context.Context, store libraryAPI, tok, playlistID string, current, target []string) error {
	if playlistID == "" {
		return &Error{Code: CodeUnknown, Message: "This playlist cannot be changed.", Detail: "playlist reorder: empty id"}
	}
	if len(current) != len(target) {
		return &Error{Code: CodeUnknown, Message: "The playlist changed. Reopen it and try again.", Detail: "playlist reorder: length mismatch"}
	}
	working := append([]string(nil), current...)
	for i := range target {
		if working[i] == target[i] {
			continue
		}
		j := -1
		for k := i + 1; k < len(working); k++ {
			if working[k] == target[i] {
				j = k
				break
			}
		}
		if j < 0 {
			return &Error{Code: CodeUnknown, Message: "The playlist changed. Reopen it and try again.", Detail: "playlist reorder: target entry missing"}
		}
		if err := store.ReorderPlaylistTracks(ctx, tok, playlistID, j, i); err != nil {
			return err
		}
		moved := working[j]
		copy(working[i+1:j+1], working[i:j])
		working[i] = moved
	}
	return nil
}
