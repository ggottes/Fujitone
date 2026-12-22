package fujitone

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/SyngUp/amcore-hiro-go/ampapi"
	"github.com/SyngUp/amcore-hiro-go/ampapi/browse"
	"github.com/SyngUp/amcore-hiro-go/amsdk"
)

// fakePageBrowser implements pageBrowser with canned pages so the page kind
// dispatch is tested without any network.
type fakePageBrowser struct {
	album          *browse.RichAlbumPage
	playlist       *browse.RichPlaylistPage
	artist         *browse.RichArtistPage
	curator        *browse.Page
	multiroom      *browse.Page
	room           *browse.Page
	grouping       *browse.Page
	recommendation *browse.Page
	label          *browse.Page
	view           *browse.Page
	artistView     *browse.Page
	charts         *browse.Page
	chart          *browse.Page
	roomNext       *browse.Page
	err            error
	calls          []string
	lastView       string
	lastArtistView string
	lastChartsUse  string
	lastChartPath  string
	lastRoomNext   string
}

func (f *fakePageBrowser) record(name string) { f.calls = append(f.calls, name) }

func (f *fakePageBrowser) RichAlbum(context.Context, string, string, browse.DetailOptions) (*browse.RichAlbumPage, error) {
	f.record("album")
	if f.err != nil {
		return nil, f.err
	}
	return f.album, nil
}

func (f *fakePageBrowser) RichPlaylist(context.Context, string, string, browse.DetailOptions) (*browse.RichPlaylistPage, error) {
	f.record("playlist")
	if f.err != nil {
		return nil, f.err
	}
	return f.playlist, nil
}

func (f *fakePageBrowser) RichArtist(context.Context, string, string, browse.DetailOptions) (*browse.RichArtistPage, error) {
	f.record("artist")
	if f.err != nil {
		return nil, f.err
	}
	return f.artist, nil
}

func (f *fakePageBrowser) Curator(context.Context, string, string, browse.EditorialOptions) (*browse.Page, error) {
	f.record("curator")
	return f.curator, f.err
}

func (f *fakePageBrowser) MultiRoom(context.Context, string, string, browse.EditorialOptions) (*browse.Page, error) {
	f.record("multiroom")
	return f.multiroom, f.err
}

func (f *fakePageBrowser) Room(context.Context, string, string, browse.EditorialOptions) (*browse.Page, error) {
	f.record("room")
	return f.room, f.err
}

func (f *fakePageBrowser) Grouping(context.Context, string, string, browse.EditorialOptions) (*browse.Page, error) {
	f.record("grouping")
	return f.grouping, f.err
}

func (f *fakePageBrowser) RecommendationSeeAll(context.Context, string, string, browse.ListenNowOptions) (*browse.Page, error) {
	f.record("recommendation")
	return f.recommendation, f.err
}

func (f *fakePageBrowser) RecordLabel(context.Context, string, string, browse.DetailOptions) (*browse.Page, error) {
	f.record("label")
	return f.label, f.err
}

func (f *fakePageBrowser) ResourceView(_ context.Context, _ string, resourceType, _, view, next string, _ browse.DetailOptions) (*browse.Page, error) {
	f.record("view")
	f.lastView = resourceType + "|" + view + "|" + next
	return f.view, f.err
}

func (f *fakePageBrowser) ArtistView(_ context.Context, _ string, _ string, view, next string, _ browse.DetailOptions) (*browse.Page, error) {
	f.record("artist-view")
	f.lastArtistView = view + "|" + next
	return f.artistView, f.err
}

func (f *fakePageBrowser) Charts(_ context.Context, _ string, opts browse.ChartsOptions) (*browse.Page, error) {
	f.record("charts")
	f.lastChartsUse = opts.Genre
	return f.charts, f.err
}

func (f *fakePageBrowser) ChartPage(_ context.Context, path string, _ browse.ChartsOptions) (*browse.Page, error) {
	f.record("chart")
	f.lastChartPath = path
	return f.chart, f.err
}

func (f *fakePageBrowser) RoomNext(_ context.Context, nextPath string, _ browse.EditorialOptions) (*browse.Page, error) {
	f.record("room-next")
	f.lastRoomNext = nextPath
	return f.roomNext, f.err
}

func decodePageResult(t *testing.T, res *Result) pageJSON {
	t.Helper()
	if !res.OK || res.Error != nil {
		t.Fatalf("page result = ok=%v error=%+v, want ok", res.OK, res.Error)
	}
	var out pageJSON
	if err := json.Unmarshal([]byte(res.Data), &out); err != nil {
		t.Fatalf("page JSON %q: %v", res.Data, err)
	}
	return out
}

func samplePage() *browse.Page {
	return &browse.Page{
		Title: "Editorial Room",
		Sections: []browse.Section{{
			Title: "Featured",
			Style: browse.ShelfHero,
			Items: []browse.Item{
				{Kind: browse.ItemPlaylist, ID: "pl.1", Title: "A Mix", Subtitle: "Apple Music"},
				{
					Kind:   browse.ItemLink,
					ID:     "link-1",
					Title:  "Charts",
					URL:    "https://music.apple.com/us/charts",
					Target: &browse.StoreTarget{Kind: browse.TargetCharts, GenreID: "20", Path: "/charts"},
				},
			},
			MoreTarget: &browse.StoreTarget{Kind: browse.TargetRoom, ID: "ra.room.9", Path: "/rooms/9"},
			Next:       "next-token",
		}},
		Next: "page-next",
	}
}

func TestPageWithEditorialKinds(t *testing.T) {
	c := newTestCore(t)
	for _, kind := range []string{"curator", "multiroom", "room", "grouping", "recommendation"} {
		t.Run(kind, func(t *testing.T) {
			fake := &fakePageBrowser{
				curator:        samplePage(),
				multiroom:      samplePage(),
				room:           samplePage(),
				grouping:       samplePage(),
				recommendation: samplePage(),
			}
			res := c.pageWith("", fake, "tr", "tok", kind, "id-1")
			out := decodePageResult(t, res)
			if out.Kind != kind {
				t.Fatalf("kind = %q, want %q", out.Kind, kind)
			}
			if out.Title != "Editorial Room" || len(out.Sections) != 1 {
				t.Fatalf("page = %+v", out)
			}
			sec := out.Sections[0]
			if sec.Kind != "hero" || len(sec.Items) != 2 {
				t.Fatalf("section = %+v", sec)
			}
			if sec.MoreKind != "room" || sec.MoreID != "ra.room.9" || sec.MorePath != "/rooms/9" || sec.Next != "next-token" {
				t.Fatalf("section more = %+v", sec)
			}
			link := sec.Items[1]
			if link.Kind != "link" || link.TargetKind != "charts" || link.TargetGenreID != "20" || link.TargetPath != "/charts" {
				t.Fatalf("link item = %+v", link)
			}
			if out.Next != "page-next" {
				t.Fatalf("next = %q, want page-next", out.Next)
			}
			if len(fake.calls) != 1 || fake.calls[0] != kind {
				t.Fatalf("calls = %v, want [%s]", fake.calls, kind)
			}
		})
	}
}

func TestPageWithAlbumPlaylistArtist(t *testing.T) {
	c := newTestCore(t)
	t.Run("album", func(t *testing.T) {
		fake := &fakePageBrowser{album: &browse.RichAlbumPage{
			Album:  browse.Item{Kind: browse.ItemAlbum, ID: "1", Title: "Abbey Road", Subtitle: "The Beatles", ImageURL: "art"},
			Notes:  "Notes",
			Tracks: []browse.Item{{Kind: browse.ItemSong, ID: "s1", Title: "Come Together"}},
			Sections: []browse.Section{{
				Title: "More by The Beatles",
				Style: browse.ShelfSquare,
				Items: []browse.Item{{Kind: browse.ItemAlbum, ID: "2", Title: "Let It Be"}},
			}},
		}}
		out := decodePageResult(t, c.pageWith("", fake, "us", "", "album", "1"))
		if out.Kind != "album" || out.Title != "Abbey Road" || out.Subtitle != "The Beatles" || out.Description != "Notes" {
			t.Fatalf("album page = %+v", out)
		}
		if len(out.Sections) != 2 || out.Sections[0].Kind != "tracks" || out.Sections[0].Items[0].ID != "s1" {
			t.Fatalf("album sections = %+v", out.Sections)
		}
	})
	t.Run("playlist", func(t *testing.T) {
		fake := &fakePageBrowser{playlist: &browse.RichPlaylistPage{
			Playlist:    browse.Item{Kind: browse.ItemPlaylist, ID: "pl.1", Title: "Chill", Subtitle: "sub"},
			CuratorName: "Apple Music",
			Description: "Desc",
			Tracks:      []browse.Item{{Kind: browse.ItemSong, ID: "s1", Title: "One"}},
		}}
		out := decodePageResult(t, c.pageWith("", fake, "us", "", "playlist", "pl.1"))
		if out.Kind != "playlist" || out.Subtitle != "Apple Music" || out.Description != "Desc" {
			t.Fatalf("playlist page = %+v", out)
		}
		if len(out.Sections) != 1 || out.Sections[0].Kind != "tracks" {
			t.Fatalf("playlist sections = %+v", out.Sections)
		}
	})
	t.Run("artist", func(t *testing.T) {
		fake := &fakePageBrowser{artist: &browse.RichArtistPage{
			Artist:   browse.Item{Kind: browse.ItemArtist, ID: "9", Title: "The Beatles"},
			Bio:      "Bio",
			TopSongs: []browse.Item{{Kind: browse.ItemSong, ID: "s1", Title: "Hey Jude"}},
			Albums:   []browse.Item{{Kind: browse.ItemAlbum, ID: "2", Title: "Let It Be"}},
		}}
		out := decodePageResult(t, c.pageWith("", fake, "us", "", "artist", "9"))
		if out.Kind != "artist" || out.Title != "The Beatles" || out.Description != "Bio" {
			t.Fatalf("artist page = %+v", out)
		}
		if len(out.Sections) != 2 || out.Sections[1].Title != "Albums" || out.Sections[1].Kind != "square" {
			t.Fatalf("artist sections = %+v", out.Sections)
		}
	})
}

func TestPageWithFailures(t *testing.T) {
	c := newTestCore(t)
	t.Run("recommendation needs a token", func(t *testing.T) {
		fake := &fakePageBrowser{recommendation: samplePage()}
		res := c.pageWith("", fake, "us", "", "recommendation", "rec.1")
		if res.OK || res.Error == nil {
			t.Fatalf("recommendation without token = ok=%v error=%+v, want failure", res.OK, res.Error)
		}
		if len(fake.calls) != 0 {
			t.Fatalf("recommendation called the client without a token: %v", fake.calls)
		}
	})
	t.Run("unknown kind", func(t *testing.T) {
		fake := &fakePageBrowser{}
		res := c.pageWith("", fake, "us", "", "mystery", "1")
		if res.OK || res.Error == nil || !strings.Contains(res.Error.Detail, "page kind mystery") {
			t.Fatalf("unknown kind = ok=%v error=%+v", res.OK, res.Error)
		}
	})
	t.Run("network error", func(t *testing.T) {
		fake := &fakePageBrowser{err: errors.New("offline")}
		res := c.pageWith("", fake, "us", "", "room", "1")
		if res.OK || res.Error == nil || res.Error.Code != CodeUnknown {
			t.Fatalf("network error = ok=%v error=%+v", res.OK, res.Error)
		}
	})
}

func TestStationPageJSON(t *testing.T) {
	info := ampapi.StationInfo{
		ID:         "ra.1",
		Name:       "Apple Music 1",
		Format:     "tracks",
		ArtworkURL: "https://example.test/station.jpg",
	}
	songs := []amsdk.Song{
		{CatalogID: "s1", Title: "One", ArtistName: "A", AlbumName: "Al"},
		{CatalogID: "", LibraryID: ""},
		{CatalogID: "s2", Title: "Two", ArtistName: "B"},
	}
	page := stationPageJSON(info, songs)
	if page.Kind != "station" || page.Title != "Apple Music 1" || page.Subtitle != "tracks" {
		t.Fatalf("station page = %+v", page)
	}
	if page.ImageURL != info.ArtworkURL || page.WideURL != info.ArtworkURL {
		t.Fatalf("station art = %+v", page)
	}
	if len(page.Sections) != 1 || page.Sections[0].Kind != "tracks" {
		t.Fatalf("station sections = %+v", page.Sections)
	}
	items := page.Sections[0].Items
	if len(items) != 2 || items[0].ID != "s1" || items[1].ID != "s2" {
		t.Fatalf("station items = %+v", items)
	}
	if items[0].Kind != "song" || items[0].Title != "One" || items[0].Subtitle != "A" {
		t.Fatalf("station song item = %+v", items[0])
	}
}

func TestToItemCarriesTargetAndSectionsCarryMore(t *testing.T) {
	it := browse.Item{
		Kind:   browse.ItemLink,
		ID:     "l1",
		Title:  "A link",
		URL:    "https://music.apple.com/room",
		Target: &browse.StoreTarget{Kind: browse.TargetRoom, ID: "r.1"},
	}
	item := toItem(it)
	if item.TargetKind != "room" || item.TargetID != "r.1" {
		t.Fatalf("toItem target = %+v", item)
	}
	// A link with no target keeps only its URL; the Kotlin layer routes it.
	plain := toItem(browse.Item{Kind: browse.ItemLink, ID: "l2", Title: "Web", URL: "https://music.apple.com"})
	if plain.TargetKind != "" || plain.URL != "https://music.apple.com" {
		t.Fatalf("plain link = %+v", plain)
	}
	// Empty non-text sections are dropped; text paragraphs survive.
	secs := toSections([]browse.Section{
		{Title: "Empty", Style: browse.ShelfSquare},
		{Title: "About", Style: browse.ShelfText, Subtitle: "Words"},
	})
	if len(secs) != 1 || secs[0].Kind != "text" || secs[0].Subtitle != "Words" {
		t.Fatalf("toSections = %+v", secs)
	}
}

func TestPageWithCatalogKinds(t *testing.T) {
	c := newTestCore(t)
	grid := func(title string, next string) *browse.Page {
		return &browse.Page{
			Title: title,
			Sections: []browse.Section{{
				Title: title,
				Style: browse.ShelfGrid,
				Items: []browse.Item{{Kind: browse.ItemAlbum, ID: "2", Title: "Let It Be"}},
				Next:  next,
			}},
			Next: next,
		}
	}
	t.Run("label", func(t *testing.T) {
		fake := &fakePageBrowser{label: &browse.Page{
			Title:       "Blue Note",
			Description: "Jazz label",
			Sections: []browse.Section{{
				Title: "Top Releases",
				Style: browse.ShelfSquare,
				Items: []browse.Item{{Kind: browse.ItemAlbum, ID: "7", Title: "Blue Train"}},
				Next:  "/v1/catalog/us/record-labels/99/view/top-releases?offset=30",
				MoreTarget: &browse.StoreTarget{
					Kind:         browse.TargetResourceView,
					ResourceType: "record-labels",
					ID:           "99",
					View:         "top-releases",
				},
			}},
		}}
		out := decodePageResult(t, c.pageWith("", fake, "us", "", "label", "99"))
		if out.Kind != "label" || out.Title != "Blue Note" || out.Description != "Jazz label" {
			t.Fatalf("label page = %+v", out)
		}
		if len(out.Sections) != 1 || out.Sections[0].Items[0].Title != "Blue Train" {
			t.Fatalf("label sections = %+v", out.Sections)
		}
		sec := out.Sections[0]
		if sec.MoreKind != "view" || sec.MoreResource != "record-labels" || sec.MoreID != "99" || sec.MoreView != "top-releases" {
			t.Fatalf("label section more = %+v", sec)
		}
		if sec.Next == "" {
			t.Fatalf("label section lost its next cursor: %+v", sec)
		}
		if len(fake.calls) != 1 || fake.calls[0] != "label" {
			t.Fatalf("calls = %v", fake.calls)
		}
	})
	t.Run("view", func(t *testing.T) {
		fake := &fakePageBrowser{view: grid("Top Releases", "/next/view")}
		out := decodePageResult(t, c.pageWithReq("", fake, "us", "", pageRequest{
			Kind: "view", ID: "99", ResourceType: "record-labels", View: "top-releases",
		}))
		if out.Kind != "view" || out.Next != "/next/view" {
			t.Fatalf("view page = %+v", out)
		}
		if fake.lastView != "record-labels|top-releases|" {
			t.Fatalf("view args = %q", fake.lastView)
		}
	})
	t.Run("artist-view", func(t *testing.T) {
		fake := &fakePageBrowser{artistView: grid("Full Albums", "/next/artist")}
		out := decodePageResult(t, c.pageWithReq("", fake, "us", "", pageRequest{
			Kind: "artist-view", ID: "9", View: "full-albums",
		}))
		if out.Kind != "artist-view" || out.Next != "/next/artist" || out.Title != "Full Albums" {
			t.Fatalf("artist-view page = %+v", out)
		}
		if fake.lastArtistView != "full-albums|" {
			t.Fatalf("artist view args = %q", fake.lastArtistView)
		}
	})
	t.Run("charts all music", func(t *testing.T) {
		fake := &fakePageBrowser{charts: &browse.Page{
			Title: "Charts",
			Sections: []browse.Section{{
				Title:      "Top Songs",
				Style:      browse.ShelfTracks,
				Items:      []browse.Item{{Kind: browse.ItemSong, ID: "s1", Title: "One"}},
				MoreTarget: &browse.StoreTarget{Kind: browse.TargetChart, Path: "/v1/catalog/us/charts?chart=songs"},
			}},
		}}
		out := decodePageResult(t, c.pageWith("", fake, "us", "", "charts", "34"))
		if out.Kind != "charts" || out.Title != "Charts" || len(out.Sections) != 1 {
			t.Fatalf("charts page = %+v", out)
		}
		if fake.lastChartsUse != "" {
			t.Fatalf("genre 34 = %q, want all music", fake.lastChartsUse)
		}
		sec := out.Sections[0]
		if sec.MoreKind != "chart" || sec.MorePath != "/v1/catalog/us/charts?chart=songs" {
			t.Fatalf("chart more = %+v", sec)
		}
	})
	t.Run("charts with genre", func(t *testing.T) {
		fake := &fakePageBrowser{charts: &browse.Page{Title: "Charts"}}
		decodePageResult(t, c.pageWithReq("", fake, "us", "", pageRequest{Kind: "charts", ID: "20", GenreID: "20"}))
		if fake.lastChartsUse != "20" {
			t.Fatalf("genre = %q, want 20", fake.lastChartsUse)
		}
	})
	t.Run("chart", func(t *testing.T) {
		fake := &fakePageBrowser{chart: grid("Top Songs", "/next/chart")}
		out := decodePageResult(t, c.pageWithReq("", fake, "us", "", pageRequest{
			Kind: "chart", Path: "/v1/catalog/us/charts?chart=songs",
		}))
		if out.Kind != "chart" || out.Next != "/next/chart" || out.Title != "Top Songs" {
			t.Fatalf("chart page = %+v", out)
		}
		if fake.lastChartPath != "/v1/catalog/us/charts?chart=songs" {
			t.Fatalf("chart path = %q", fake.lastChartPath)
		}
	})
}

func TestPageWithContinuationNext(t *testing.T) {
	c := newTestCore(t)
	nextPage := &browse.Page{
		Sections: []browse.Section{{
			Style: browse.ShelfGrid,
			Items: []browse.Item{{Kind: browse.ItemAlbum, ID: "3", Title: "More"}},
			Next:  "/next/2",
		}},
		Next: "/next/2",
	}
	t.Run("view next", func(t *testing.T) {
		fake := &fakePageBrowser{view: nextPage}
		out := decodePageResult(t, c.pageWithReq("", fake, "us", "", pageRequest{
			Kind: "view", ID: "99", ResourceType: "record-labels", View: "top-releases", Next: "/next/1",
		}))
		if out.Next != "/next/2" || fake.lastView != "record-labels|top-releases|/next/1" {
			t.Fatalf("view next = %+v args=%q", out, fake.lastView)
		}
	})
	t.Run("artist-view next", func(t *testing.T) {
		fake := &fakePageBrowser{artistView: nextPage}
		out := decodePageResult(t, c.pageWithReq("", fake, "us", "", pageRequest{
			Kind: "artist-view", ID: "9", View: "full-albums", Next: "/next/a1",
		}))
		if out.Next != "/next/2" || fake.lastArtistView != "full-albums|/next/a1" {
			t.Fatalf("artist-view next = %+v args=%q", out, fake.lastArtistView)
		}
	})
	t.Run("chart next", func(t *testing.T) {
		fake := &fakePageBrowser{chart: nextPage}
		out := decodePageResult(t, c.pageWithReq("", fake, "us", "", pageRequest{
			Kind: "chart", Path: "/v1/catalog/us/charts?chart=songs", Next: "/next/c1",
		}))
		if out.Next != "/next/2" || fake.lastChartPath != "/next/c1" {
			t.Fatalf("chart next = %+v args=%q", out, fake.lastChartPath)
		}
	})
	t.Run("room next", func(t *testing.T) {
		fake := &fakePageBrowser{roomNext: nextPage}
		out := decodePageResult(t, c.pageWithReq("", fake, "us", "", pageRequest{
			Kind: "room", ID: "r.1", Next: "/next/r1",
		}))
		if out.Next != "/next/2" || fake.lastRoomNext != "/next/r1" {
			t.Fatalf("room next = %+v args=%q", out, fake.lastRoomNext)
		}
	})
}

func TestPageWithMissingViewArguments(t *testing.T) {
	c := newTestCore(t)
	cases := []pageRequest{
		{Kind: "view", ID: "99"},
		{Kind: "view", ID: "99", ResourceType: "record-labels"},
		{Kind: "artist-view", ID: "9"},
		{Kind: "chart"},
	}
	for _, req := range cases {
		fake := &fakePageBrowser{view: samplePage(), artistView: samplePage(), chart: samplePage()}
		res := c.pageWithReq("", fake, "us", "", req)
		if res.OK || res.Error == nil {
			t.Fatalf("%+v = ok=%v error=%+v, want failure", req, res.OK, res.Error)
		}
		if len(fake.calls) != 0 {
			t.Fatalf("%+v called the client: %v", req, fake.calls)
		}
	}
}

func TestPageCacheServesFreshAndStale(t *testing.T) {
	c := newTestCore(t)
	fake := &fakePageBrowser{room: samplePage()}
	first := c.pageWith("", fake, "us", "", "room", "r.1")
	if !first.OK || len(fake.calls) != 1 {
		t.Fatalf("first call = %+v calls=%v", first, fake.calls)
	}
	// A fresh entry answers without calling the client again.
	second := c.pageWith("", fake, "us", "", "room", "r.1")
	if !second.OK || second.Data != first.Data || len(fake.calls) != 1 {
		t.Fatalf("fresh hit refetched: calls=%v", fake.calls)
	}
	// Expire the entry: the page is fetched again.
	base := time.Now()
	offset := 2 * c.pages.ttl
	c.pages.now = func() time.Time { return base.Add(offset) }
	third := c.pageWith("", fake, "us", "", "room", "r.1")
	if !third.OK || len(fake.calls) != 2 {
		t.Fatalf("stale entry was not refetched: calls=%v", fake.calls)
	}
	// Expire it again; a failed refresh keeps the last page instead of an error.
	offset = 4 * c.pages.ttl
	fake.err = errors.New("offline")
	fourth := c.pageWith("", fake, "us", "", "room", "r.1")
	if !fourth.OK || fourth.Data != first.Data || len(fake.calls) != 3 {
		t.Fatalf("stale fallback = %+v calls=%v", fourth, fake.calls)
	}
	// Another storefront has an entry of its own.
	other := c.pageWith("", &fakePageBrowser{room: samplePage()}, "tr", "", "room", "r.1")
	if !other.OK {
		t.Fatalf("other storefront = %+v", other)
	}
}

func TestToItemParsesAppleWebLink(t *testing.T) {
	cases := []struct {
		url, kind, id string
	}{
		{"https://music.apple.com/us/album/abbey-road/1441164426", "album", "1441164426"},
		{"https://music.apple.com/tr/artist/the-beatles/136975", "artist", "136975"},
		{"https://music.apple.com/us/playlist/essentials/pl.u-abc123", "playlist", "pl.u-abc123"},
		{"https://music.apple.com/us/charts", "charts", ""},
	}
	for _, tc := range cases {
		item := toItem(browse.Item{Kind: browse.ItemLink, ID: "l", Title: "Apple", URL: tc.url})
		if item.TargetKind != tc.kind || item.TargetID != tc.id {
			t.Fatalf("%s = target %q/%q, want %q/%q", tc.url, item.TargetKind, item.TargetID, tc.kind, tc.id)
		}
	}
	for _, raw := range []string{"https://example.test/album/x/1", "https://music.apple.com/us/song/x/1"} {
		item := toItem(browse.Item{Kind: browse.ItemLink, ID: "l", Title: "Web", URL: raw})
		if item.TargetKind != "" {
			t.Fatalf("%s should stay a web link, got target %q", raw, item.TargetKind)
		}
	}
}
