/**
 * The app in a real browser with a real server, which has to serve it and to accept new accounts:
 * `make test-web`.
 */

import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import type { Browser, BrowserContext, Page } from "playwright-core";
import { assertNoKeptKey, keptKeyCount, launch, SERVER, signIn } from "#tests/app.ts";
import { fixtureNight, PASSWORD, signUp, uploadNights } from "#tests/demo.ts";

const username = `web_${Date.now()}`;

let browser: Browser;
let token: string;
let newest: string;
/** What the browser stores after signing in, so that not every test does it again. */
let signedIn: Awaited<ReturnType<BrowserContext["storageState"]>>;

before(async () => {
  token = await signUp(SERVER, username);
  ({ newest } = await uploadNights(SERVER, token, 20));
  browser = await launch();
  const page = await browser.newPage({ baseURL: SERVER });
  await signIn(page, username);
  signedIn = await page.context().storageState();
  await page.close();
});

after(() => browser?.close());

/** Opens a page of the app, signed in. Any error in the browser fails the test. */
async function open(path: string, width: number, run: (page: Page) => Promise<void>) {
  const context = await browser.newContext({
    baseURL: SERVER,
    storageState: signedIn,
    viewport: { width, height: 900 },
    locale: "en-US",
    // Not where the nights were, so a time by the clock of the browser would show.
    timezoneId: "America/New_York",
  });
  const page = await context.newPage();
  const problems: string[] = [];
  page.on("pageerror", (error) => problems.push(error.message));
  page.on("request", (request) => {
    if (new URL(request.url()).origin !== new URL(SERVER).origin) problems.push(request.url());
  });
  try {
    await page.goto(path);
    await run(page);
    assert.deepEqual(problems, []);
  } finally {
    await context.close();
  }
}

test("a wrong password says so and shows nothing", async () => {
  const page = await browser.newPage({ baseURL: SERVER });
  await page.goto(`/nights/${newest}`);
  await page.getByLabel("Username").fill(username);
  await page.getByLabel("Password").fill("not the password");
  await page.getByRole("button", { name: "Sign In" }).click();
  await page.getByRole("alert").waitFor();
  assert.equal(await page.locator("nav").count(), 0);
  await page.close();
});

test("nights are filtered by date and tag", () =>
  open("/nights?days=30", 1440, async (page) => {
    const rows = page.locator("button.timeline-row");
    await rows.first().waitFor();
    const all = await rows.count();
    // One of the twenty nights was forgotten.
    assert.equal(all, 19);

    await page.getByLabel("Tag", { exact: true }).selectOption("workout");
    await page.waitForFunction((count) => {
      const found = document.querySelectorAll("button.timeline-row").length;
      return found > 0 && found < count;
    }, all);
    assert.match(page.url(), /tag=workout/);

    await page.getByLabel("Tag", { exact: true }).selectOption("");
    await page.getByRole("button", { name: "Custom Range" }).click();
    const daysAgo = (count: number) =>
      new Date(Date.now() - count * 24 * 3_600_000).toISOString().slice(0, 10);
    await page.getByLabel("First Day").fill(daysAgo(3));
    await page.getByLabel("Last Day").fill(daysAgo(2));
    await page.locator("dialog button[type=submit]").click();
    await page.waitForFunction(() => document.querySelectorAll("button.timeline-row").length === 2);
  }));

test("the browser calculates a night by the clock of the bedroom", () =>
  open(`/nights/${newest}`, 1440, async (page) => {
    await page.locator(".night-charts svg").first().waitFor();
    const { report, night } = await fixtureNight(SERVER, token, newest);
    assert.ok(report?.estimate);
    const { asleepSeconds, wokeUpMs, efficiency } = report.estimate.statistics;
    assert.ok(asleepSeconds !== null && wokeUpMs !== null && efficiency !== null);
    const minutes = Math.round(asleepSeconds / 60);
    const text = await page.locator("main").innerText();
    const asleep = `${Math.floor(minutes / 60)}h ${String(minutes % 60).padStart(2, "0")}m`;
    const woke = new Intl.DateTimeFormat("en-US", {
      timeStyle: "short",
      timeZone: "Asia/Kolkata",
    }).format(night.startedAtMs + wokeUpMs);
    for (const expected of [
      asleep,
      `${Math.round(efficiency)}%`,
      `Set To ${woke}`,
      "India Standard Time",
      "Estimate",
      "Entered Or Corrected",
      "Window open, slept through the storm.",
      "Late Screen",
      "4 Of 5",
      "Dismissed",
    ]) {
      assert.ok(text.includes(expected), `${expected} is missing in: ${text}`);
    }
  }));

test("a night without its readings says so and has no numbers", () =>
  open("/nights", 1440, async (page) => {
    const row = page.locator("button.timeline-row", { hasText: "No Data" });
    await row.click();
    await page.getByRole("link", { name: "Open Night" }).click();
    await page.locator("main .empty").waitFor();
    assert.equal(await page.locator(".night-charts svg").count(), 0);
  }));

test("every chart of the trends has a table", () =>
  open("/trends", 1440, async (page) => {
    await page.locator(".card").first().waitFor();
    const buttons = page.getByRole("button", { name: "Show As Table" });
    const count = await buttons.count();
    assert.equal(count, 6);
    for (let left = count; left > 0; left--) await buttons.first().click();
    assert.equal(await page.locator(".card table").count(), count);
  }));

test("a note is found by its words", () =>
  open("/search", 1440, async (page) => {
    await page.getByRole("searchbox").fill("THROUGH the storm");
    await page.getByRole("button", { name: "Search", exact: true }).click();
    await page.locator(".results > li").first().waitFor();
    assert.equal(await page.locator(".results > li").count(), 1);
  }));

test("no page is wider than a phone", () =>
  open("/nights", 360, async (page) => {
    for (const path of ["/nights", `/nights/${newest}`, "/trends", "/search?text=storm"]) {
      await page.goto(path);
      await page.locator("main h1").waitFor();
      await page.waitForLoadState("networkidle");
      const over = await page.evaluate(
        () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
      );
      assert.equal(over, 0, path);
    }
  }));

test("an assistant reads with a token until it is revoked", () =>
  open("/nights", 1440, async (page) => {
    await page.getByRole("button", { name: "Menu" }).click();
    await page.getByRole("button", { name: "Settings" }).click();
    await page.getByRole("tab", { name: "Devices And Access" }).click();
    await page.getByRole("button", { name: "Connect An Assistant" }).click();
    await page.getByLabel("Name Of The Assistant").fill("Test Assistant");
    await page.getByLabel("Your Password").fill(PASSWORD);
    await page.getByRole("button", { name: "Create Token" }).click();
    const access = await page.getByTestId("token").innerText();

    const ask = () =>
      fetch(`${SERVER}/mcp`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${access}`,
          "Content-Type": "application/json",
          Accept: "application/json, text/event-stream",
        },
        body: JSON.stringify({
          jsonrpc: "2.0",
          id: 1,
          method: "tools/call",
          params: { name: "list_nights", arguments: { limit: 1 } },
        }),
      });
    const answer = await (await ask()).json();
    assert.equal(answer.result.structuredContent.nights[0].id, newest);
    assert.ok(!JSON.stringify(answer).includes("storm"), "the note is private");

    await page.getByRole("button", { name: "Revoke Test Assistant" }).click();
    await page
      .getByRole("button", { name: "Revoke Test Assistant" })
      .waitFor({ state: "detached" });
    assert.equal((await ask()).status, 401);
  }));

test("signing out in one tab signs out the other", () =>
  open("/nights", 1440, async (page) => {
    // The other tests still need the first session.
    await page.evaluate(() => localStorage.clear());
    await signIn(page, username);
    const other = await page.context().newPage();
    await other.goto("/trends");
    await other.locator(".card").first().waitFor();
    await page.getByRole("button", { name: "Menu" }).click();
    await page.getByText("Sign Out").click();
    await other.getByLabel("Password").waitFor();
    assert.equal(await other.locator(".card").count(), 0);
  }));

test(
  "signing out erases the kept key while a report still waits for the vault",
  { timeout: 45_000 },
  () =>
    open("/nights", 1440, async (page) => {
      // Use a separate session so the remaining tests can still open their saved context.
      await page.evaluate(() => localStorage.removeItem("morpheus.session"));
      await signIn(page, username);
      await page.waitForLoadState("networkidle");
      const vaultPath = (url: URL) => url.pathname === "/api/auth/vault";
      let entered = () => {};
      let release = () => {};
      const requested = new Promise<void>((resolve) => {
        entered = resolve;
      });
      const blocked = new Promise<void>((resolve) => {
        release = resolve;
      });
      await page.route(vaultPath, async (route) => {
        entered();
        await blocked;
        await route.continue().catch(() => undefined);
      });
      try {
        await page.getByRole("link", { name: "Trends" }).click();
        await requested;
        assert.equal(await keptKeyCount(page), 1);
        await page.getByRole("button", { name: "Menu" }).click();
        await page.getByText("Sign Out").click();
        await page.getByLabel("Username").waitFor();
        await assertNoKeptKey(page);
      } finally {
        release();
        await page.unroute(vaultPath);
      }
    }),
);

test("a session that ended elsewhere takes the nights off the screen", () =>
  open("/nights", 1440, async (page) => {
    await page.locator("button.timeline-row").first().waitFor();
    const response = await fetch(`${SERVER}/api/auth/sessions/revoke-others`, {
      method: "POST",
      headers: { Authorization: `Bearer ${token}` },
    });
    assert.ok(response.ok);
    // A background request may already have discovered the revocation and removed the menu.
    await page.goto("/trends");
    await page.getByLabel("Password").waitFor();
    assert.equal(await page.locator("nav, .timeline-row, .card").count(), 0);
    // The trusted vault memory and device token survive sign-out and hold no data key.
    const stored = await page.evaluate(() => Object.keys(localStorage));
    assert.ok(stored.includes(`morpheus.device.${username}`));
    assert.equal(stored.filter((key) => key.startsWith("morpheus.vault.")).length, 1);
    assert.ok(!stored.includes("morpheus.session"));
    await page.goBack();
    await page.getByLabel("Password").waitFor();
    assert.equal(await page.locator(".timeline-row").count(), 0);
  }));
