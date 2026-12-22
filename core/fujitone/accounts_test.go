package fujitone

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/SyngUp/amcore-hiro-go"
	"github.com/SyngUp/amcore-hiro-go/account"
	"github.com/SyngUp/amcore-hiro-go/fairplay"
)

type seededAccount struct {
	user       string
	storefront string
	dsid       string
}

// seedAccounts writes the same on-disk layout amcore uses for signed-in
// accounts, so the core can list, switch and remove them without a network
// login. Each account's profile and subscription are pre-cached so Accounts()
// returns immediately.
func seedAccounts(t *testing.T, c *Core, list []seededAccount, profiles map[string]accountProfile) {
	t.Helper()
	now := time.Now()
	if c.profiles == nil {
		c.profiles = map[string]*profileEntry{}
	}
	for _, acct := range list {
		id := amcore.AccountID(acct.user)
		// amcore.Open gets c.stateDir and keeps accounts under its own
		// "accounts" folder inside it.
		dir := filepath.Join(c.stateDir, "accounts", id)
		if err := os.MkdirAll(dir, 0o700); err != nil {
			t.Fatalf("mkdir %s: %v", dir, err)
		}
		devID, err := fairplay.IdentityFromUsername(acct.user)
		if err != nil {
			t.Fatalf("IdentityFromUsername(%s): %v", acct.user, err)
		}
		prof := &account.DeviceProfile{
			AndroidID:  devID.AndroidID,
			GUID:       devID.GUID,
			DeviceID:   devID.DeviceID,
			Storefront: acct.storefront,
			State: account.StateBody{
				Profile:       account.ProfileStore,
				ProfileData:   make([]byte, 60),
				Secondary:     make([]byte, 272),
				EncryptedSeed: make([]byte, 32),
				ExtraData:     make([]byte, 8),
			},
		}
		sess := &account.StoreSession{
			DSID:          acct.dsid,
			PasswordToken: "test-password-token",
			Storefront:    acct.storefront,
			GUID:          devID.GUID,
		}
		if err := account.SaveProfile(filepath.Join(dir, "device.json"), prof); err != nil {
			t.Fatalf("SaveProfile: %v", err)
		}
		if err := account.SaveRunSession(filepath.Join(dir, "session.json"), sess); err != nil {
			t.Fatalf("SaveRunSession: %v", err)
		}
		rawID, _ := json.Marshal(map[string]string{"username": acct.user})
		if err := os.WriteFile(filepath.Join(dir, "identity.json"), rawID, 0o600); err != nil {
			t.Fatalf("write identity: %v", err)
		}
		if p, ok := profiles[id]; ok {
			c.profiles[id] = &profileEntry{
				name:               p.Name,
				avatarURL:          p.AvatarURL,
				subscriptionActive: p.SubscriptionActive,
				subscriptionState:  p.SubscriptionState,
				profileAt:          now,
				subAt:              now,
			}
		}
	}
}

func decodeAccounts(t *testing.T, c *Core) []accountInfo {
	t.Helper()
	res := c.Accounts()
	if !res.OK || res.Error != nil {
		t.Fatalf("Accounts() = ok=%v error=%+v", res.OK, res.Error)
	}
	var out []accountInfo
	if err := json.Unmarshal([]byte(res.Data), &out); err != nil {
		t.Fatalf("Accounts() data %q: %v", res.Data, err)
	}
	return out
}

func TestMultiAccountListSwitchAndRemove(t *testing.T) {
	c := newTestCore(t)
	active := true
	inactive := false
	aliceID := amcore.AccountID("alice@example.test")
	bobID := amcore.AccountID("bob@example.test")
	seedAccounts(t, c, []seededAccount{
		{"alice@example.test", "143441-1,29", "10001"},
		{"bob@example.test", "143462-9,29", "10002"},
	}, map[string]accountProfile{
		aliceID: {Name: "Alice", AvatarURL: "https://example.test/alice.jpg", SubscriptionActive: &active, SubscriptionState: "active"},
		bobID:   {Name: "Bob", SubscriptionActive: &inactive, SubscriptionState: "none"},
	})

	accounts := decodeAccounts(t, c)
	if len(accounts) != 2 {
		t.Fatalf("Accounts() returned %d accounts, want 2", len(accounts))
	}
	byID := map[string]accountInfo{}
	for _, a := range accounts {
		byID[a.ID] = a
	}
	alice, bob := byID[aliceID], byID[bobID]
	if alice.DisplayName != "Alice" || alice.AvatarURL == "" || alice.SubscriptionActive == nil || !*alice.SubscriptionActive {
		t.Fatalf("alice = %+v", alice)
	}
	if bob.DisplayName != "Bob" || bob.SubscriptionActive == nil || *bob.SubscriptionActive || bob.SubscriptionState != "none" {
		t.Fatalf("bob = %+v", bob)
	}
	if alice.Default == bob.Default {
		t.Fatalf("exactly one account must be default: alice=%v bob=%v", alice.Default, bob.Default)
	}

	// Signing out without an id must refuse while two accounts exist.
	if res := c.SignOut("", false); res.OK || res.Error == nil || res.Error.Code != CodeAccounts {
		t.Fatalf("SignOut(\"\", false) with two accounts = ok=%v error=%+v, want %q", res.OK, res.Error, CodeAccounts)
	}

	if res := c.SetDefaultAccount(bobID); !res.OK || res.Error != nil {
		t.Fatalf("SetDefaultAccount(bob) = %+v", res.Error)
	}
	accounts = decodeAccounts(t, c)
	for _, a := range accounts {
		if a.ID == bobID && !a.Default {
			t.Fatalf("bob is not default after SetDefaultAccount: %+v", a)
		}
		if a.ID == aliceID && a.Default {
			t.Fatalf("alice is still default after SetDefaultAccount: %+v", a)
		}
	}

	if res := c.SignOut(aliceID, false); !res.OK || res.Error != nil {
		t.Fatalf("SignOut(alice) = %+v", res.Error)
	}
	if _, ok := c.profiles[aliceID]; ok {
		t.Fatal("SignOut left alice's profile cache entry behind")
	}
	accounts = decodeAccounts(t, c)
	if len(accounts) != 1 || accounts[0].ID != bobID || !accounts[0].Default {
		t.Fatalf("after removing alice, accounts = %+v", accounts)
	}
	if !c.SignedIn() {
		t.Fatal("SignedIn() = false while bob is still signed in")
	}

	if res := c.SignOut(bobID, false); !res.OK || res.Error != nil {
		t.Fatalf("SignOut(bob) = %+v", res.Error)
	}
	if c.SignedIn() {
		t.Fatal("SignedIn() = true after removing the last account")
	}
	if accounts := decodeAccounts(t, c); len(accounts) != 0 {
		t.Fatalf("Accounts() after removing both = %+v", accounts)
	}
}
