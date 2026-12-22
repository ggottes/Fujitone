package fujitone

import (
	"context"

	"github.com/SyngUp/amcore-hiro-go/ampapi/browse"
)

// searchLandingFetch fetches Apple's search landing page. It is a variable so
// tests can stand in for the network without an account.
var searchLandingFetch = func(ctx context.Context, bc *browse.Client, storefront string, opts browse.SearchOptions) (*browse.Page, error) {
	return bc.SearchLanding(ctx, storefront, opts)
}

// SearchLanding returns the browse page Apple shows on the Search tab before a
// term is typed: its search categories and editorial shelves. Network call:
// run it off the main thread.
func (c *Core) SearchLanding(accountID string) *Result {
	return c.searchLanding(accountID)
}

func (c *Core) searchLanding(accountID string) *Result {
	bc, sf, tok, err := c.editorial(accountID)
	if err != nil {
		return fail(err)
	}
	page, err := searchLandingFetch(accountCtx(accountID), bc, sf, browse.SearchOptions{
		MediaUserToken: tok,
		Language:       c.languageForStorefront(sf),
	})
	if err != nil {
		return fail(err)
	}
	return c.searchLandingFromPage(accountID, page)
}

// searchLandingFromPage turns a fetched landing page into the bridge's page
// JSON and folds its cards into the search hints for the account.
func (c *Core) searchLandingFromPage(accountID string, page *browse.Page) *Result {
	c.notePageHints(accountID, page)
	return ok(toPage(page))
}
