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

	personalState library.PersonalState
	ratings       map[string]int
	removedAlbums []string
	removedLists  []string
	removedSongs  []string
	moves         [][2]int
	createdNames  []string
	renamed       []string
	deleted       []string
	addedTracks   []string
	removedTracks []string
	ratingsSet    []ratingSet
}

type ratingSet struct {
	id    string
	value int
	add   bool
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
	return f.personalState, f.err
}
func (f *fakeLibrary) RemoveLibraryAlbum(_ context.Context, _, id string) error {
	f.removedAlbums = append(f.removedAlbums, id)
	return f.err
}
func (f *fakeLibrary) RemoveLibraryPlaylist(_ context.Context, _, id string) error {
	f.removedLists = append(f.removedLists, id)
	return f.err
}
func (f *fakeLibrary) RemoveLibrarySong(_ context.Context, _, id string) error {
	f.removedSongs = append(f.removedSongs, id)
	return f.err
}
func (f *fakeLibrary) CreatePlaylist(_ context.Context, _, name, _ string) (library.Item, error) {
	f.createdNames = append(f.createdNames, name)
	return library.Item{ID: "p.new"}, f.err
}
func (f *fakeLibrary) RenamePlaylist(_ context.Context, _, id, name string) error {
	f.renamed = append(f.renamed, id+":"+name)
	return f.err
}
func (f *fakeLibrary) DeletePlaylist(_ context.Context, _, id string) error {
	f.deleted = append(f.deleted, id)
	return f.err
}
func (f *fakeLibrary) AddPlaylistTracks(_ context.Context, _, id string, ids []string) error {
	f.addedTracks = append(f.addedTracks, id+":"+strings.Join(ids, ","))
	return f.err
}
func (f *fakeLibrary) RemovePlaylistTracks(_ context.Context, _, id string, ids []string) error {
	f.removedTracks = append(f.removedTracks, id+":"+strings.Join(ids, ","))
	return f.err
}
func (f *fakeLibrary) ReorderPlaylistTracks(_ context.Context, _, _ string, from, to int) error {
	f.moves = append(f.moves, [2]int{from, to})
	return f.err
}
func (f *fakeLibrary) SongRatingsBatch(_ context.Context, _ string, _ []string) (map[string]int, error) {
	return f.ratings, f.err
}
func (f *fakeLibrary) SetSongRating(_ context.Context, _, id string, value int, add bool) (string, error) {
	f.ratingsSet = append(f.ratingsSet, ratingSet{id: id, value: value, add: add})
	return "i.rated", f.err
}
func (f *fakeLibrary) RemoveSongRating(_ context.Context, _, id string) error {
	f.ratingsSet = append(f.ratingsSet, ratingSet{id: id, value: 0})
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

func TestCallSongMenuReportsRatingAndLibraryState(t *testing.T) {
	store := &fakeLibrary{
		ratings:       map[string]int{"111": 1, "222": -1, "i.5": -1},
		personalState: library.PersonalState{InLibrary: true, LibraryID: "i.5"},
	}
	ctx := context.Background()

	liked, err := callSongMenu(ctx, store, "tok", "us", "111")
	if err != nil {
		t.Fatalf("callSongMenu(111) error: %v", err)
	}
	if liked.LikeStatus != 1 || !liked.InLibrary || liked.RemoveFromLibraryToken != "i.5" || liked.AddToLibraryToken != "" {
		t.Fatalf("callSongMenu(111) = %+v, want liked in library with remove token i.5", liked)
	}

	// Not in the library: no removal token, the catalog id adds it back.
	store.personalState = library.PersonalState{}
	notSaved, err := callSongMenu(ctx, store, "tok", "us", "222")
	if err != nil {
		t.Fatalf("callSongMenu(222) error: %v", err)
	}
	if notSaved.LikeStatus != -1 || notSaved.InLibrary || notSaved.AddToLibraryToken != "222" || notSaved.RemoveFromLibraryToken != "" {
		t.Fatalf("callSongMenu(222) = %+v, want disliked, not in library, add token 222", notSaved)
	}

	// A library song (i.*) is already in the library under its own id.
	librarySong, err := callSongMenu(ctx, store, "tok", "us", "i.5")
	if err != nil {
		t.Fatalf("callSongMenu(i.5) error: %v", err)
	}
	if librarySong.LikeStatus != -1 || !librarySong.InLibrary || librarySong.RemoveFromLibraryToken != "i.5" || librarySong.AddToLibraryToken != "" {
		t.Fatalf("callSongMenu(i.5) = %+v, want in library with remove token i.5", librarySong)
	}
}

func TestCallLibrarySaveHandlesSongs(t *testing.T) {
	ctx := context.Background()
	store := &fakeLibrary{personalState: library.PersonalState{InLibrary: true, LibraryID: "i.9"}}

	added, err := callLibrarySave(ctx, store, "tok", "us", "song", "111", true)
	if err != nil || added.ID != "l.added" {
		t.Fatalf("save song on = %+v err=%v, want l.added", added, err)
	}
	// A catalog id is resolved to its library id before removal.
	if _, err := callLibrarySave(ctx, store, "tok", "us", "songs", "111", false); err != nil {
		t.Fatalf("save song off (catalog id) error: %v", err)
	}
	if len(store.removedSongs) != 1 || store.removedSongs[0] != "i.9" {
		t.Fatalf("removed songs = %v, want [i.9]", store.removedSongs)
	}
	if _, err := callLibrarySave(ctx, store, "tok", "us", "song", "i.7", false); err != nil {
		t.Fatalf("save song off (library id) error: %v", err)
	}
	if len(store.removedSongs) != 2 || store.removedSongs[1] != "i.7" {
		t.Fatalf("removed songs = %v, want [i.9 i.7]", store.removedSongs)
	}
	// Already a library resource: on is a no-op.
	if out, err := callLibrarySave(ctx, store, "tok", "us", "song", "i.7", true); err != nil || out.ID != "i.7" {
		t.Fatalf("save library song on = %+v err=%v, want i.7", out, err)
	}
	if len(store.removedSongs) != 2 {
		t.Fatalf("save library song on removed something: %v", store.removedSongs)
	}
}

func TestRunPlaylistOpDispatchesEveryWrite(t *testing.T) {
	ctx := context.Background()
	store := &fakeLibrary{}
	if out, err := runPlaylistOp(ctx, store, "tok", libraryPlaylistRequest{Op: "create", Title: "Road Trip"}); err != nil {
		t.Fatalf("create error: %v", err)
	} else if saved, ok := out.(librarySaveJSON); !ok || saved.ID != "p.new" {
		t.Fatalf("create = %#v, want p.new", out)
	}
	if len(store.createdNames) != 1 || store.createdNames[0] != "Road Trip" {
		t.Fatalf("created names = %v", store.createdNames)
	}
	if _, err := runPlaylistOp(ctx, store, "tok", libraryPlaylistRequest{Op: "rename", ID: "p.1", Title: "New"}); err != nil {
		t.Fatalf("rename error: %v", err)
	}
	if len(store.renamed) != 1 || store.renamed[0] != "p.1:New" {
		t.Fatalf("renamed = %v", store.renamed)
	}
	if _, err := runPlaylistOp(ctx, store, "tok", libraryPlaylistRequest{Op: "addTracks", ID: "p.1", TrackIDs: []string{"111", "222"}}); err != nil {
		t.Fatalf("addTracks error: %v", err)
	}
	if len(store.addedTracks) != 1 || store.addedTracks[0] != "p.1:111,222" {
		t.Fatalf("added tracks = %v", store.addedTracks)
	}
	if _, err := runPlaylistOp(ctx, store, "tok", libraryPlaylistRequest{Op: "removeTracks", ID: "p.1", TrackIDs: []string{"i.2"}}); err != nil {
		t.Fatalf("removeTracks error: %v", err)
	}
	if len(store.removedTracks) != 1 || store.removedTracks[0] != "p.1:i.2" {
		t.Fatalf("removed tracks = %v", store.removedTracks)
	}
	if _, err := runPlaylistOp(ctx, store, "tok", libraryPlaylistRequest{Op: "delete", ID: "p.1"}); err != nil {
		t.Fatalf("delete error: %v", err)
	}
	if len(store.deleted) != 1 || store.deleted[0] != "p.1" {
		t.Fatalf("deleted = %v", store.deleted)
	}
	if _, err := runPlaylistOp(ctx, store, "tok", libraryPlaylistRequest{Op: "nope"}); err == nil {
		t.Fatal("unknown playlist op must fail")
	}
}

func TestRunPlaylistOpReorderTurnsOrderChangeIntoMoves(t *testing.T) {
	ctx := context.Background()
	store := &fakeLibrary{}
	current := []string{"a", "b", "c", "d"}
	target := []string{"c", "a", "d", "b"}
	if _, err := runPlaylistOp(ctx, store, "tok", libraryPlaylistRequest{
		Op: "reorder", ID: "p.1", Current: current, Target: target,
	}); err != nil {
		t.Fatalf("reorder error: %v", err)
	}
	if len(store.moves) != 2 || store.moves[0] != [2]int{2, 0} || store.moves[1] != [2]int{3, 2} {
		t.Fatalf("moves = %v, want [[2 0] [3 2]]", store.moves)
	}
	// Applying the recorded moves to the current order reproduces the target.
	working := append([]string(nil), current...)
	for _, m := range store.moves {
		moved := working[m[0]]
		copy(working[m[0]:], working[m[0]+1:])
		working = append(working[:len(working)-1], "")
		copy(working[m[1]+1:], working[m[1]:len(working)-1])
		working[m[1]] = moved
	}
	for i := range target {
		if working[i] != target[i] {
			t.Fatalf("after moves = %v, want %v", working, target)
		}
	}
	// A reorder that changes nothing sends no moves.
	store.moves = nil
	if _, err := runPlaylistOp(ctx, store, "tok", libraryPlaylistRequest{
		Op: "reorder", ID: "p.1", Current: current, Target: current,
	}); err != nil || len(store.moves) != 0 {
		t.Fatalf("no-op reorder moves=%v err=%v", store.moves, err)
	}
	// Mismatched or unfamiliar entries are rejected rather than guessed.
	if _, err := runPlaylistOp(ctx, store, "tok", libraryPlaylistRequest{
		Op: "reorder", ID: "p.1", Current: current, Target: target[:3],
	}); err == nil {
		t.Fatal("length mismatch reorder must fail")
	}
	if _, err := runPlaylistOp(ctx, store, "tok", libraryPlaylistRequest{
		Op: "reorder", ID: "p.1", Current: current, Target: []string{"z", "b", "c", "d"},
	}); err == nil {
		t.Fatal("unknown target entry reorder must fail")
	}
}

func TestCallRateMapsStatusesToRatings(t *testing.T) {
	ctx := context.Background()
	store := &fakeLibrary{}
	for _, status := range []string{"LIKE", "like", "DISLIKE", "INDIFFERENT"} {
		if err := callRate(ctx, store, "tok", "111", status); err != nil {
			t.Fatalf("callRate(%s) error: %v", status, err)
		}
	}
	want := []ratingSet{
		{id: "111", value: 1, add: true},
		{id: "111", value: 1, add: true},
		{id: "111", value: -1},
		{id: "111", value: 0},
	}
	if len(store.ratingsSet) != len(want) {
		t.Fatalf("ratings = %+v, want %+v", store.ratingsSet, want)
	}
	for i := range want {
		if store.ratingsSet[i] != want[i] {
			t.Fatalf("ratings[%d] = %+v, want %+v", i, store.ratingsSet[i], want[i])
		}
	}
	if err := callRate(ctx, store, "tok", "111", "BOGUS"); err == nil {
		t.Fatal("unknown rating status must fail")
	}
}

func TestCallPlaylistOwnedFollowsCanEditAndCatalogRule(t *testing.T) {
	ctx := context.Background()
	store := &fakeLibrary{
		byKind: map[library.Kind][]library.Item{
			library.KindPlaylists: {
				{ID: "p.mine", Type: "library-playlists", Name: "Mine", CanEdit: true},
				{ID: "p.saved", Type: "library-playlists", Name: "Saved", CanEdit: false},
			},
		},
	}
	if owned, err := callPlaylistOwned(ctx, store, "tok", "p.mine"); err != nil || !owned {
		t.Fatalf("owned(p.mine) = %v err=%v, want true", owned, err)
	}
	if owned, err := callPlaylistOwned(ctx, store, "tok", "p.saved"); err != nil || owned {
		t.Fatalf("owned(p.saved) = %v err=%v, want false", owned, err)
	}
	if owned, err := callPlaylistOwned(ctx, store, "tok", "pl.catalog"); err != nil || owned {
		t.Fatalf("owned(pl.catalog) = %v err=%v, want false", owned, err)
	}
	if owned, err := callPlaylistOwned(ctx, store, "tok", "p.missing"); err != nil || owned {
		t.Fatalf("owned(p.missing) = %v err=%v, want false", owned, err)
	}
}
