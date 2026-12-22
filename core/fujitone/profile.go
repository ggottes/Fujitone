package fujitone

import (
	"context"
	"strings"
	"sync"
	"time"

	"github.com/SyngUp/amcore-hiro-go"
	"github.com/SyngUp/amcore-hiro-go/ampapi"
)

// Account profiles come from Apple's own Music endpoints, the same two Ringo
// reads: /v1/me/social-profile for the display name and avatar, and
// /v1/me/account?meta=subscription for whether the account can play. The
// profile is kept for a day and the subscription for ten minutes; a failure is
// tried again sooner rather than hammering Apple every time the UI redraws.
const (
	profileTTL            = 24 * time.Hour
	profileRetryTTL       = 2 * time.Minute
	subscriptionTTL       = 10 * time.Minute
	subscriptionRetryTTL  = time.Minute
	accountProfileTimeout = 8 * time.Second
)

type profileEntry struct {
	name               string
	avatarURL          string
	subscriptionActive *bool
	subscriptionState  string
	profileAt          time.Time
	profileTried       time.Time
	subAt              time.Time
	subTried           time.Time
}

type accountProfile struct {
	Name               string
	AvatarURL          string
	SubscriptionActive *bool
	SubscriptionState  string
}

func cloneProfileEntry(e *profileEntry) accountProfile {
	if e == nil {
		return accountProfile{}
	}
	out := accountProfile{
		Name:              e.name,
		AvatarURL:         e.avatarURL,
		SubscriptionState: e.subscriptionState,
	}
	if e.subscriptionActive != nil {
		v := *e.subscriptionActive
		out.SubscriptionActive = &v
	}
	return out
}

// accountProfileFor returns what is known about an account, fetching the
// profile and subscription status when their cache entries are missing or
// stale. A fetch failure leaves earlier values in place and is retried later.
func (c *Core) accountProfileFor(ctx context.Context, mgr *amcore.Manager, accountID, selector string) accountProfile {
	id := strings.TrimSpace(accountID)
	selector = strings.TrimSpace(selector)
	if selector == "" {
		selector = id
	}
	now := time.Now()

	c.profileMu.Lock()
	if c.profiles == nil {
		c.profiles = map[string]*profileEntry{}
	}
	entry := c.profiles[id]
	if entry == nil {
		entry = &profileEntry{}
		c.profiles[id] = entry
	}
	needProfile := entry.profileAt.IsZero() || now.Sub(entry.profileAt) >= profileTTL
	if needProfile && !entry.profileTried.IsZero() && now.Sub(entry.profileTried) < profileRetryTTL {
		needProfile = false
	}
	needSub := entry.subAt.IsZero() || now.Sub(entry.subAt) >= subscriptionTTL
	if needSub && !entry.subTried.IsZero() && now.Sub(entry.subTried) < subscriptionRetryTTL {
		needSub = false
	}
	c.profileMu.Unlock()

	if needProfile || needSub {
		fetchCtx, cancel := context.WithTimeout(ctx, accountProfileTimeout)
		defer cancel()
		var wg sync.WaitGroup
		if needProfile {
			wg.Add(1)
			go func() {
				defer wg.Done()
				c.fetchAccountProfile(fetchCtx, mgr, id, selector)
			}()
		}
		if needSub {
			wg.Add(1)
			go func() {
				defer wg.Done()
				c.fetchSubscriptionStatus(fetchCtx, mgr, id, selector)
			}()
		}
		wg.Wait()
	}

	c.profileMu.Lock()
	defer c.profileMu.Unlock()
	return cloneProfileEntry(c.profiles[id])
}

func (c *Core) fetchAccountProfile(ctx context.Context, mgr *amcore.Manager, id, selector string) {
	now := time.Now()
	var (
		name   string
		avatar string
		ok     bool
	)
	tok, err := mgr.MediaUserToken(ctx, selector, false)
	if err == nil && strings.TrimSpace(tok.MusicToken) != "" {
		prof, perr := mgr.AMPClient().UserProfile(ctx, tok.MusicToken)
		if perr != nil && ampapi.IsUserTokenRejected(perr) {
			if refreshed, rerr := mgr.MediaUserToken(ctx, selector, true); rerr == nil && strings.TrimSpace(refreshed.MusicToken) != "" && refreshed.MusicToken != tok.MusicToken {
				prof, perr = mgr.AMPClient().UserProfile(ctx, refreshed.MusicToken)
			}
		}
		if perr == nil {
			name = strings.TrimSpace(prof.Name)
			avatar = strings.TrimSpace(prof.AvatarURL)
			ok = true
		}
	}
	c.profileMu.Lock()
	defer c.profileMu.Unlock()
	if c.profiles == nil {
		c.profiles = map[string]*profileEntry{}
	}
	entry := c.profiles[id]
	if entry == nil {
		entry = &profileEntry{}
		c.profiles[id] = entry
	}
	entry.profileTried = now
	if ok {
		entry.name = name
		entry.avatarURL = avatar
		entry.profileAt = now
	}
}

func (c *Core) fetchSubscriptionStatus(ctx context.Context, mgr *amcore.Manager, id, selector string) {
	now := time.Now()
	sub, err := mgr.SubscriptionStatus(ctx, selector)
	if err != nil {
		c.profileMu.Lock()
		if entry := c.profiles[id]; entry != nil {
			entry.subTried = now
		}
		c.profileMu.Unlock()
		return
	}
	var active *bool
	if sub.Active != nil {
		v := *sub.Active
		active = &v
	}
	c.profileMu.Lock()
	defer c.profileMu.Unlock()
	if c.profiles == nil {
		c.profiles = map[string]*profileEntry{}
	}
	entry := c.profiles[id]
	if entry == nil {
		entry = &profileEntry{}
		c.profiles[id] = entry
	}
	entry.subscriptionActive = active
	entry.subscriptionState = sub.State
	entry.subAt = now
	entry.subTried = now
}

func applyAccountProfile(info *accountInfo, p accountProfile) {
	info.DisplayName = p.Name
	info.AvatarURL = p.AvatarURL
	info.SubscriptionState = p.SubscriptionState
	info.SubscriptionActive = nil
	if p.SubscriptionActive != nil {
		v := *p.SubscriptionActive
		info.SubscriptionActive = &v
	}
}

func (c *Core) forgetAccountProfile(accountID string) {
	c.profileMu.Lock()
	defer c.profileMu.Unlock()
	delete(c.profiles, strings.TrimSpace(accountID))
}
