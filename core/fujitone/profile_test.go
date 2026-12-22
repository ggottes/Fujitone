package fujitone

import (
	"context"
	"encoding/json"
	"testing"
	"time"
)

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
