package fujitone

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/SyngUp/amcore-hiro-go/ampapi"
)

type profileRoundTrip func(*http.Request) (*http.Response, error)

func (f profileRoundTrip) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func TestAccountProfileUsesFreshCache(t *testing.T) {
	c := newTestCore(t)
	now := time.Now()
	active := true
	c.profiles = map[string]*profileEntry{
		"acct-1": {
			name:               "Ada Lovelace",
			avatarURL:          "https://example.test/avatar.jpg",
			subscriptionActive: &active,
			subscriptionState:  "active",
			profileAt:          now,
			subAt:              now,
		},
	}
	// A nil manager would panic if the fresh cache entries were ignored and a
	// network fetch were attempted.
	p := c.accountProfileFor(context.Background(), nil, "acct-1", "acct-1")
	if p.Name != "Ada Lovelace" || p.AvatarURL == "" || p.SubscriptionState != "active" {
		t.Fatalf("accountProfileFor() = %+v", p)
	}
	if p.SubscriptionActive == nil || !*p.SubscriptionActive {
		t.Fatalf("subscription active = %v, want true", p.SubscriptionActive)
	}
}

func TestAccountProfileRetriesSubscriptionAfterBackoff(t *testing.T) {
	c := newTestCore(t)
	now := time.Now()
	// A failed subscription fetch just now must not be retried on every UI
	// redraw; the cached state survives and the entry stays stale.
	c.profiles = map[string]*profileEntry{
		"acct-1": {
			subscriptionState: "none",
			profileAt:         now,
			subTried:          now,
		},
	}
	p := c.accountProfileFor(context.Background(), nil, "acct-1", "acct-1")
	if p.SubscriptionState != "none" || p.SubscriptionActive != nil {
		t.Fatalf("accountProfileFor() during retry backoff = %+v", p)
	}
	if entries := len(c.profiles); entries != 1 {
		t.Fatalf("profiles map has %d entries, want 1", entries)
	}
}

func TestParseWebProfileName(t *testing.T) {
	cases := []struct {
		name string
		raw  string
		want string
	}{
		{
			name: "inline name",
			raw:  `{"data":[{"id":"p1","type":"personal-social-profiles","attributes":{"name":" Ada Lovelace ","isOnboarded":true}}]}`,
			want: "Ada Lovelace",
		},
		{
			name: "resolved resource",
			raw:  `{"data":[{"id":"p1","type":"personal-social-profiles"}],"resources":{"personal-social-profiles":{"p1":{"id":"p1","type":"personal-social-profiles","attributes":{"name":"Grace Hopper"}}}}}`,
			want: "Grace Hopper",
		},
		{name: "no data", raw: `{"data":[]}`, want: ""},
		{name: "empty name", raw: `{"data":[{"attributes":{"name":"  "}}]}`, want: ""},
		{name: "invalid json", raw: `not json`, want: ""},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if got := parseWebProfileName([]byte(tc.raw)); got != tc.want {
				t.Fatalf("parseWebProfileName(%s) = %q, want %q", tc.raw, got, tc.want)
			}
		})
	}
}

func TestFetchWebProfileNameCallsWebProfileEndpoint(t *testing.T) {
	var gotPath, gotToken string
	var gotQuery map[string][]string
	client := ampapi.NewClient(ampapi.Config{
		DisableEdge:            true,
		DeveloperTokenProvider: func(context.Context, bool) (string, time.Time, error) { return "dev", time.Time{}, nil },
		HTTPClient: &http.Client{Transport: profileRoundTrip(func(r *http.Request) (*http.Response, error) {
			gotPath = r.URL.Path
			gotToken = r.Header.Get("Media-User-Token")
			gotQuery = r.URL.Query()
			body := `{"data":[{"id":"p1","attributes":{"name":"Taylor"}}]}`
			return &http.Response{
				StatusCode: http.StatusOK,
				Header:     make(http.Header),
				Body:       io.NopCloser(strings.NewReader(body)),
			}, nil
		})},
	})
	if got := fetchWebProfileName(context.Background(), client, "valid-media-user-token"); got != "Taylor" {
		t.Fatalf("fetchWebProfileName() = %q, want Taylor", got)
	}
	if gotPath != "/v1/me/social/profile" {
		t.Fatalf("path = %q, want /v1/me/social/profile", gotPath)
	}
	if gotToken != "valid-media-user-token" {
		t.Fatal("media-user-token header missing")
	}
	if len(gotQuery["include"]) == 0 || gotQuery["include"][0] != "social-profile" {
		t.Fatalf("include query = %v, want social-profile", gotQuery["include"])
	}
	if len(gotQuery["platform"]) == 0 || gotQuery["platform"][0] != "web" {
		t.Fatalf("platform query = %v, want web", gotQuery["platform"])
	}
}

func TestForgetAccountProfileDropsCacheEntry(t *testing.T) {
	c := newTestCore(t)
	c.profiles = map[string]*profileEntry{"acct-1": {name: "Ada"}}
	c.forgetAccountProfile("acct-1")
	if _, ok := c.profiles["acct-1"]; ok {
		t.Fatal("forgetAccountProfile left the cache entry behind")
	}
}

func TestApplyAccountProfileCopiesSubscriptionPointer(t *testing.T) {
	active := true
	info := accountInfo{ID: "acct-1", Name: "ada@example.test"}
	applyAccountProfile(&info, accountProfile{
		Name:               "Ada Lovelace",
		AvatarURL:          "https://example.test/avatar.jpg",
		SubscriptionActive: &active,
		SubscriptionState:  "active",
	})
	active = false
	if info.DisplayName != "Ada Lovelace" || info.AvatarURL == "" {
		t.Fatalf("profile fields not applied: %+v", info)
	}
	if info.SubscriptionActive == nil || !*info.SubscriptionActive {
		t.Fatalf("subscription pointer was shared or dropped: %+v", info.SubscriptionActive)
	}
	raw, err := json.Marshal(info)
	if err != nil {
		t.Fatalf("marshal accountInfo: %v", err)
	}
	var doc map[string]any
	if err := json.Unmarshal(raw, &doc); err != nil {
		t.Fatalf("unmarshal accountInfo: %v", err)
	}
	for _, key := range []string{"displayName", "avatarUrl", "subscriptionActive", "subscriptionState"} {
		if _, ok := doc[key]; !ok {
			t.Fatalf("accountInfo JSON missing %q: %s", key, raw)
		}
	}
}
