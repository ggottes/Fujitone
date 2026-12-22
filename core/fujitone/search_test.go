package fujitone

import (
	"context"
	"encoding/json"
	"strings"
	"testing"

	"github.com/SyngUp/amcore-hiro-go/ampapi/browse"
	"github.com/SyngUp/amcore-hiro-go/amsdk"
)

func TestSearchLandingMapsSectionsAndCards(t *testing.T) {
	c := newTestCore(t)
	page := &browse.Page{
		Title: "Search",
		Sections: []browse.Section{
			{
				Title: "Categories",
				Style: browse.ShelfBrick,
				Items: []browse.Item{
					{
						Kind:     browse.ItemLink,
						ID:       "grouping:123",
						Title:    "Pop",
						Subtitle: "Category",
						ImageURL: "https://is1-ssl.mzstatic.com/image/thumb/cat/source/{w}x{h}bb.jpg",
						Target:   &browse.StoreTarget{Kind: browse.TargetGrouping, ID: "123"},
					},
				},
			},
			{
				Title: "Activities",
				Style: browse.ShelfSquare,
				Items: []browse.Item{
					{Kind: browse.ItemPlaylist, ID: "pl.1", Title: "Chill Mix", Subtitle: "Apple Music"},
				},
			},
			{
				Title: "Empty",
				Style: browse.ShelfSquare,
			},
		},
	}
	res := c.searchLandingFromPage("", page)
	if !res.OK || res.Error != nil {
		t.Fatalf("searchLandingFromPage = ok=%v error=%+v", res.OK, res.Error)
	}
	var out pageJSON
	if err := json.Unmarshal([]byte(res.Data), &out); err != nil {
		t.Fatalf("landing data %q: %v", res.Data, err)
	}
	if out.Title != "Search" || len(out.Sections) != 2 {
		t.Fatalf("landing = %+v, want Search with 2 sections", out)
	}
	first := out.Sections[0]
	if first.Title != "Categories" || first.Kind != "brick" || len(first.Items) != 1 {
		t.Fatalf("first section = %+v", first)
	}
	item := first.Items[0]
	if item.Title != "Pop" || item.TargetKind != "grouping" || item.TargetID != "123" {
		t.Fatalf("category item = %+v", item)
	}
	if second := out.Sections[1]; second.Kind != "square" || second.Items[0].Kind != "playlist" {
		t.Fatalf("second section = %+v", second)
	}
}

func TestSearchLandingWithoutAccountReturnsTypedError(t *testing.T) {
	c := newTestCore(t)
	res := c.Call("searchLanding", `{}`)
	if res.OK || res.Error == nil || res.Error.Code != CodeNoAccount {
		t.Fatalf("Call(searchLanding) = ok=%v error=%+v, want %q", res.OK, res.Error, CodeNoAccount)
	}
}

// A fixture search: both the plain "search" call and the "searchMore" alias
// must trim the term, forward the types, limit and offset, and map Apple's
// groups and their next offsets into the bridge's rows.
func TestSearchMapsGroupsAndPassesTypesAndOffset(t *testing.T) {
	for _, method := range []string{"search", "searchMore"} {
		t.Run(method, func(t *testing.T) {
			c := newTestCore(t)
			var gotTerm string
			var gotOpts browse.SearchOptions
			prev := searchFetch
			searchFetch = func(_ context.Context, _ *amsdk.Client, term string, opts browse.SearchOptions) (browse.SearchResult, error) {
				gotTerm, gotOpts = term, opts
				return browse.SearchResult{
					Term: term,
					Groups: []browse.SearchGroup{
						{Key: "top", Name: "Top Results", Style: browse.ShelfSquare, Items: []browse.Item{
							{Kind: browse.ItemSong, ID: "s1", Title: "Hey Jude", Artists: "The Beatles"},
						}},
						{Key: "albums", Name: "Albums", Style: browse.ShelfSquare, NextOffset: 25, Items: []browse.Item{
							{Kind: browse.ItemAlbum, ID: "a1", Title: "Abbey Road", Artists: "The Beatles"},
						}},
					},
				}, nil
			}
			t.Cleanup(func() { searchFetch = prev })

			res := c.Call(method, `{"term":"  beatles ","types":["songs","albums"],"limit":10,"offset":25}`)
			if !res.OK || res.Error != nil {
				t.Fatalf("Call(%s) = ok=%v error=%+v", method, res.OK, res.Error)
			}
			if gotTerm != "beatles" {
				t.Fatalf("term = %q, want the trimmed term", gotTerm)
			}
			if strings.Join(gotOpts.Types, ",") != "songs,albums" || gotOpts.Limit != 10 || gotOpts.Offset != 25 {
				t.Fatalf("opts = %+v", gotOpts)
			}
			var out searchJSON
			if err := json.Unmarshal([]byte(res.Data), &out); err != nil {
				t.Fatalf("data %q: %v", res.Data, err)
			}
			if out.Term != "beatles" || len(out.Groups) != 2 {
				t.Fatalf("out = %+v", out)
			}
			first := out.Groups[0]
			if first.Key != "top" || len(first.Items) != 1 || first.Items[0].Kind != "song" || first.Items[0].Title != "Hey Jude" {
				t.Fatalf("first group = %+v", first)
			}
			second := out.Groups[1]
			if second.Key != "albums" || second.NextOffset != 25 || len(second.Items) != 1 || second.Items[0].Kind != "album" {
				t.Fatalf("second group = %+v", second)
			}
		})
	}
}
