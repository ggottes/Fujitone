package fujitone

import (
	"context"
	"errors"
	"strings"
	"testing"

	"github.com/SyngUp/amcore-hiro-go/ampapi/library"
)

// fakeLibrary implements libraryAPI with canned listings so the library kind
// dispatch, sorting, filtering and paging are tested without any network.
type fakeLibrary struct {
	byKind     map[library.Kind][]library.Item
	recent     []library.Item
	pins       []library.Pin
	artist     library.ArtistDetail
	err        error
	pinErr     error
	sortSeen   []string
	favSeen    []bool
	lastOffset []int
	lastLimit  []int

	personalStations []library.Station
	recentStations   []library.Station
	stationErr       error
	recentStationErr error
}

func newFakeLibrary(kind library.Kind, items []library.Item) *fakeLibrary {
	return &fakeLibrary{byKind: map[library.Kind][]library.Item{kind: items}}
}

func (f *fakeLibrary) Items(_ context.Context, _ string, kind library.Kind, opts library.ItemsOptions) (library.Page, error) {
	if f.err != nil {
		return library.Page{}, f.err
	}
	f.sortSeen = append(f.sortSeen, opts.Sort)
	f.favSeen = append(f.favSeen, opts.FavoritesOnly)
	f.lastOffset = append(f.lastOffset, opts.Offset)
	f.lastLimit = append(f.lastLimit, opts.Limit)
	all := f.byKind[kind]
	if kind == library.KindArtists && opts.Sort != "" && opts.Sort != "name" {
		return library.Page{}, errors.New("artists only accept name sort")
	}
	if opts.FavoritesOnly {
		// Canned listings do not carry a favorite flag; mirror Apple by
		// returning the listing as-is so the caller's option is asserted.
	}
	start := opts.Offset
	if start > len(all) {
		start = len(all)
	}
	end := len(all)
	if opts.Limit > 0 && start+opts.Limit < end {
		end = start + opts.Limit
	}
	return library.Page{Items: all[start:end], Total: len(all), HasMore: end < len(all)}, nil
}

func (f *fakeLibrary) RecentlyAdded(_ context.Context, _ string, offset, limit int) (library.Page, error) {
	if f.err != nil {
		return library.Page{}, f.err
	}
	all := f.recent
	start := offset
	if start > len(all) {
		start = len(all)
	}
	end := len(all)
	if limit > 0 && start+limit < end {
		end = start + limit
	}
	return library.Page{Items: all[start:end], Total: len(all), HasMore: end < len(all)}, nil
}

func (f *fakeLibrary) ListPins(context.Context, string) ([]library.Pin, error) {
	if f.err != nil {
		return nil, f.err
	}
	return f.pins, nil
}

func (f *fakeLibrary) AddPin(context.Context, string, string) error { return f.pinErr }
func (f *fakeLibrary) RemovePin(context.Context, string, string) error {
	return f.pinErr
}
func (f *fakeLibrary) ReorderPin(context.Context, string, string, string) error { return f.pinErr }
func (f *fakeLibrary) LibraryArtist(context.Context, string, string) (library.ArtistDetail, error) {
	if f.err != nil {
		return library.ArtistDetail{}, f.err
	}
	return f.artist, nil
}
func (f *fakeLibrary) PlaylistFolders(context.Context, string, string, int, int) (library.Folder, error) {
	return library.Folder{}, f.err
}
func (f *fakeLibrary) ResourcePersonalState(context.Context, string, string, string, string) (library.PersonalState, error) {
	return library.PersonalState{}, f.err
}
func (f *fakeLibrary) RemoveLibraryAlbum(context.Context, string, string) error { return f.pinErr }
func (f *fakeLibrary) RemoveLibraryPlaylist(context.Context, string, string) error {
	return f.pinErr
}
func (f *fakeLibrary) CreatePlaylist(context.Context, string, string, string) (library.Item, error) {
	return library.Item{ID: "p.new"}, f.err
}
func (f *fakeLibrary) RenamePlaylist(context.Context, string, string, string) error { return f.err }
func (f *fakeLibrary) DeletePlaylist(context.Context, string, string) error         { return f.err }
func (f *fakeLibrary) AddPlaylistTracks(context.Context, string, string, []string) error {
	return f.err
}
func (f *fakeLibrary) RemovePlaylistTracks(context.Context, string, string, []string) error {
	return f.err
}
func (f *fakeLibrary) AddToLibrary(context.Context, string, string, string) (string, error) {
	return "l.added", f.err
}
func (f *fakeLibrary) PersonalStations(context.Context, string, string) ([]library.Station, error) {
	if f.stationErr != nil {
		return nil, f.stationErr
	}
	return f.personalStations, nil
}
func (f *fakeLibrary) RecentRadioStations(context.Context, string, int) ([]library.Station, error) {
	if f.recentStationErr != nil {
		return nil, f.recentStationErr
	}
	return f.recentStations, nil
}

func TestLibraryItemKindNormalisation(t *testing.T) {
	cases := []struct {
		it   library.Item
		kind string
		id   string
	}{
		{library.Item{ID: "i.123", Type: "library-songs", CatalogID: "1440857781", Name: "Song"}, "song", "1440857781"},
		{library.Item{ID: "i.upload", Type: "library-songs", Name: "Upload"}, "song", "i.upload"},
		{library.Item{ID: "l.9", Type: "library-albums", CatalogID: "99", Name: "Album"}, "album", "99"},
		{library.Item{ID: "p.5", Type: "library-playlists", Name: "Mine"}, "playlist", "p.5"},
		{library.Item{ID: "pl.7", Type: "library-playlists", Name: "Old"}, "playlist", "pl.7"},
		{library.Item{ID: "r.4", Type: "library-artists", CatalogID: "42", Name: "Artist"}, "artist", "42"},
		{library.Item{ID: "r.5", Type: "library-artists", Name: "Local"}, "artist", "r.5"},
		{library.Item{ID: "x", Type: "library-albums", Name: "Prefix wins"}, "album", "x"},
	}
	for _, tc := range cases {
		got := libraryItem(tc.it)
		if got.Kind != tc.kind || got.ID != tc.id {
			t.Errorf("libraryItem(%s/%s) = %s/%s, want %s/%s", tc.it.ID, tc.it.Type, got.Kind, got.ID, tc.kind, tc.id)
		}
		if got.LibraryID != tc.it.ID {
			t.Errorf("libraryItem(%s) library id = %q, want %q", tc.it.ID, got.LibraryID, tc.it.ID)
		}
	}
}

func TestCallLibraryAlbumsServerPaging(t *testing.T) {
	albums := []library.Item{
		{ID: "l.1", Type: "library-albums", Name: "A"},
		{ID: "l.2", Type: "library-albums", Name: "B"},
		{ID: "l.3", Type: "library-albums", Name: "C"},
	}
	store := newFakeLibrary(library.KindAlbums, albums)
	out, err := callLibrary("", store, "tok", libraryRequest{Kind: "albums", Offset: 1, Limit: 1})
	if err != nil {
		t.Fatalf("callLibrary(albums) error: %v", err)
	}
	if len(out.Items) != 1 || out.Items[0].Title != "B" {
		t.Fatalf("callLibrary(albums) items = %+v, want [B]", out.Items)
	}
	if !out.HasMore || out.Next != "2" || out.Total != 3 {
		t.Fatalf("callLibrary(albums) page = more=%v next=%q total=%d, want true/2/3", out.HasMore, out.Next, out.Total)
	}
	if store.sortSeen[0] != "-dateAdded" {
		t.Fatalf("default sort sent = %q, want -dateAdded", store.sortSeen[0])
	}
	if store.favSeen[0] {
		t.Fatal("favorites filter sent without being asked")
	}
}

func TestCallLibrarySortsAndFiltersLocally(t *testing.T) {
	albums := []library.Item{
		{ID: "l.1", Type: "library-albums", Name: "Zebra", ArtistName: "Beta"},
		{ID: "l.2", Type: "library-albums", Name: "Apple", ArtistName: "Gamma"},
		{ID: "l.3", Type: "library-albums", Name: "Mango", ArtistName: "Alpha"},
	}
	store := newFakeLibrary(library.KindAlbums, albums)
	out, err := callLibrary("", store, "tok", libraryRequest{Kind: "albums", Sort: "artist"})
	if err != nil {
		t.Fatalf("callLibrary(sort=artist) error: %v", err)
	}
	if len(out.Items) != 3 || out.Items[0].Title != "Mango" || out.Items[1].Title != "Zebra" || out.Items[2].Title != "Apple" {
		t.Fatalf("artist sort = %+v", out.Items)
	}
	// Artist sort is local: Apple only gets its default sort.
	for _, s := range store.sortSeen {
		if s != "-dateAdded" {
			t.Fatalf("local sort sent %q to Apple", s)
		}
	}
	// Limit 100 fetches the whole list in one call (fake has 3).
	store2 := newFakeLibrary(library.KindAlbums, albums)
	filtered, err := callLibrary("", store2, "tok", libraryRequest{Kind: "albums", Sort: "name", Term: "mang"})
	if err != nil {
		t.Fatalf("callLibrary(term) error: %v", err)
	}
	if len(filtered.Items) != 1 || filtered.Items[0].Title != "Mango" {
		t.Fatalf("term filter = %+v, want [Mango]", filtered.Items)
	}
	if store2.sortSeen[0] != "name" {
		t.Fatalf("title sort sent = %q, want name", store2.sortSeen[0])
	}
	// Local-sorted list pages through offsets.
	desc, err := callLibrary("", newFakeLibrary(library.KindAlbums, albums), "tok", libraryRequest{Kind: "albums", Sort: "album_desc", Limit: 2})
	if err != nil {
		t.Fatalf("callLibrary(album_desc) error: %v", err)
	}
	if len(desc.Items) != 2 || desc.Items[0].Title != "Zebra" || desc.Items[1].Title != "Mango" || !desc.HasMore || desc.Next != "2" {
		t.Fatalf("album_desc page = %+v more=%v next=%q", desc.Items, desc.HasMore, desc.Next)
	}
	// Title sorts are handed to Apple rather than sorted locally.
	store3 := newFakeLibrary(library.KindAlbums, albums)
	if _, err := callLibrary("", store3, "tok", libraryRequest{Kind: "albums", Sort: "title_desc"}); err != nil {
		t.Fatalf("callLibrary(title_desc) error: %v", err)
	}
	if store3.sortSeen[0] != "-name" {
		t.Fatalf("title_desc sort sent = %q, want -name", store3.sortSeen[0])
	}
}

func TestCallLibraryKindDispatch(t *testing.T) {
	store := &fakeLibrary{
		byKind: map[library.Kind][]library.Item{
			library.KindSongs:   {{ID: "i.1", Type: "library-songs", CatalogID: "c1", Name: "Liked"}},
			library.KindArtists: {{ID: "r.1", Type: "library-artists", Name: "Artist"}},
			library.KindAlbums:  {{ID: "l.1", Type: "library-albums", Name: "Pop", Genre: "Pop"}, {ID: "l.2", Type: "library-albums", Name: "Rock", Genre: "Rock"}, {ID: "l.3", Type: "library-albums", Name: "More Pop", Genre: "Pop"}},
		},
		recent: []library.Item{{ID: "l.9", Type: "library-albums", Name: "New"}},
		pins:   []library.Pin{{Item: library.Item{ID: "p.1", Type: "library-playlists", Name: "Pinned"}, PinID: "pin", PositionUUID: "pos"}},
		artist: library.ArtistDetail{Name: "Artist", ArtworkURL: "art", Albums: []library.Item{{ID: "l.8", Type: "library-albums", Name: "LP"}}},
	}

	songs, err := callLibrary("", store, "tok", libraryRequest{Kind: "songs", Favorites: true})
	if err != nil || len(songs.Items) != 1 || songs.Items[0].Kind != "song" || len(songs.Songs) != 1 || songs.Songs[0].ID != "c1" {
		t.Fatalf("songs fav = %+v err=%v", songs, err)
	}
	if !store.favSeen[0] {
		t.Fatal("songs favorites did not ask Apple for favorites only")
	}

	artists, err := callLibrary("", store, "tok", libraryRequest{Kind: "artists", Sort: "title_desc"})
	if err != nil || len(artists.Items) != 1 {
		t.Fatalf("artists = %+v err=%v", artists, err)
	}
	if store.sortSeen[len(store.sortSeen)-1] != "name" {
		t.Fatalf("artist sort sent = %q, want name", store.sortSeen[len(store.sortSeen)-1])
	}

	recent, err := callLibrary("", store, "tok", libraryRequest{Kind: "recently-added"})
	if err != nil || len(recent.Items) != 1 || recent.Items[0].Title != "New" {
		t.Fatalf("recently-added = %+v err=%v", recent, err)
	}

	pins, err := callLibrary("", store, "tok", libraryRequest{Kind: "pins"})
	if err != nil || len(pins.Pins) != 1 || !pins.Pins[0].Pinned || pins.Pins[0].LibraryID != "p.1" {
		t.Fatalf("pins = %+v err=%v", pins, err)
	}

	artist, err := callLibrary("", store, "tok", libraryRequest{Kind: "artist", ID: "r.1"})
	if err != nil || artist.Title != "Artist" || len(artist.Items) != 1 || artist.Items[0].Title != "LP" {
		t.Fatalf("artist detail = %+v err=%v", artist, err)
	}

	genres, err := callLibrary("", store, "tok", libraryRequest{Kind: "genres"})
	if err != nil || len(genres.Items) != 2 || genres.Items[0].Title != "Pop" || genres.Items[0].Subtitle != "2" {
		t.Fatalf("genres = %+v err=%v", genres, err)
	}

	comps, err := callLibrary("", store, "tok", libraryRequest{Kind: "compositions"})
	if err != nil || len(comps.Items) != 0 {
		t.Fatalf("compositions = %+v err=%v, want empty", comps, err)
	}

	all, err := callLibrary("", store, "tok", libraryRequest{Kind: "all"})
	if err != nil {
		t.Fatalf("all error: %v", err)
	}
	if len(all.Liked) == 0 || len(all.Pins) != 1 || len(all.Sections) < 2 {
		t.Fatalf("all = liked=%d pins=%d sections=%d", len(all.Liked), len(all.Pins), len(all.Sections))
	}
	// Recently Added leads the shelves.
	if all.Sections[0].Title != "Recently Added" {
		t.Fatalf("all first section = %q", all.Sections[0].Title)
	}

	if _, err := callLibrary("", store, "tok", libraryRequest{Kind: "nope"}); err == nil || !strings.Contains(err.Error(), "not available") {
		t.Fatalf("unknown kind err = %v", err)
	}
	if _, err := callLibrary("", store, "tok", libraryRequest{Kind: "artist"}); err == nil {
		t.Fatal("artist kind without id must fail")
	}
}
