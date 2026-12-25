/**
 * An account with end-to-end encryption in a real browser. The server has to serve the app and to
 * accept new accounts: `make test-web`. A phone turns the encryption on, played by
 * `packages/client/examples/encrypt.rs`.
 */

import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import { readFile } from "node:fs/promises";
import { after, before, test } from "node:test";
import { promisify } from "node:util";
import type { Browser, Page } from "playwright-core";
import { launch, SERVER, signIn } from "#tests/app.ts";
import { PASSWORD, signUp, uploadNights } from "#tests/demo.ts";

const PASSPHRASE = "seven sheep jumped over it";
const username = `vault_${Date.now()}`;

let browser: Browser;
let page: Page;
let token: string;
let newest: string;
let recoveryKey: string;
/** What the pages showed while the server could read the account. */
let plain: string[];
const problems: string[] = [];

/** Plays a phone that changes the encryption of the account. */
async function changeEncryption(action: "on" | "replace" | "off"): Promise<string> {
  const program = ["run", "--quiet", "--locked", "--package", "morpheus-client"];
  const { stdout } = await promisify(execFile)(
    "cargo",
    [
      ...program,
      ...["--example", "encrypt", "--"],
      ...[action, new URL(SERVER).host, username, PASSWORD, PASSPHRASE],
    ],
    { cwd: new URL("../../..", import.meta.url) },
  );
  return stdout.trim();
}

/** Pages of the app, with what each of them shows last. */
function listPages(): [path: string, last: string][] {
  return [
    ["/nights", ".averages"],
    [`/nights/${newest}`, ".night-charts svg"],
    ["/trends", ".card"],
    ["/search?text=STORM", ".results li"],
  ];
}

/** Goes there without a reload, which would lock the page. */
async function visit(path: string) {
  await page.evaluate((path) => {
    history.pushState(null, "", path);
    dispatchEvent(new PopStateEvent("popstate"));
  }, path);
}

async function readPages(): Promise<string[]> {
  const texts = [];
  for (const [path, last] of listPages()) {
    await visit(path);
    await page.locator(last).first().waitFor();
    await page.locator('[data-loading="true"]').waitFor({ state: "detached" });
    texts.push(await page.locator("main").innerText());
  }
  return texts;
}

async function openSettings() {
  await page.getByRole("button", { name: "Menu" }).click();
  await page.getByRole("button", { name: "Settings" }).click();
}

async function unlock(way: string, secret?: string) {
  await page.getByRole("heading", { name: "Unlock Your Nights" }).waitFor();
  await page.getByLabel("Unlock With").selectOption(way);
  if (secret) await page.getByLabel(way, { exact: true }).fill(secret);
  await page.getByRole("button", { name: "Unlock", exact: true }).click();
}

before(async () => {
  token = await signUp(SERVER, username);
  ({ newest } = await uploadNights(SERVER, token, 20));
  browser = await launch();
  const context = await browser.newContext({
    baseURL: SERVER,
    viewport: { width: 1440, height: 900 },
    locale: "en-US",
    timezoneId: "America/New_York",
  });
  page = await context.newPage();
  page.setDefaultTimeout(15_000);
  page.on("pageerror", (error) => problems.push(error.message));
  await signIn(page, username);
  plain = await readPages();
  recoveryKey = await changeEncryption("on");
});

after(() => browser?.close());

test("a page that was open when encryption was turned on asks for the key", async () => {
  await visit("/nights");
  await page.getByRole("heading", { name: "Unlock Your Nights" }).waitFor();
  assert.equal(await page.locator("nav, .timeline-row").count(), 0);
  await page.getByRole("button", { name: "Sign Out" }).click();
  await page.getByLabel("Username").waitFor();
});

test("signing in unlocks, and the browser calculates what the server did", async () => {
  await signIn(page, username);
  assert.deepEqual(await readPages(), plain);
  const refused = await fetch(`${SERVER}/api/v1/nights/${newest}`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  assert.equal(refused.status, 409);
});

test("the key is gone after a reload and comes back with every way to unlock", async () => {
  const stored = await page.evaluate(() => Object.keys(localStorage));
  assert.deepEqual(stored.sort(), [
    `morpheus.device.${username}`,
    "morpheus.session",
    `morpheus.vault.${username}`,
  ]);
  await page.reload();
  await unlock("Passphrase", "not the passphrase");
  await page.getByRole("alert").waitFor();
  assert.equal(await page.locator("nav").count(), 0);
  await unlock("Passphrase", PASSPHRASE);
  await page.locator("nav").waitFor();
  for (const [way, secret] of [
    ["Recovery Key", recoveryKey],
    ["Sign-In Password", PASSWORD],
  ] as const) {
    await page.reload();
    await unlock(way, secret);
    await page.locator("nav").waitFor();
  }
  assert.deepEqual(await readPages(), plain);
});

test("a security key unlocks until it is removed", async () => {
  const devtools = await page.context().newCDPSession(page);
  await devtools.send("WebAuthn.enable");
  await devtools.send("WebAuthn.addVirtualAuthenticator", {
    options: {
      protocol: "ctap2",
      ctap2Version: "ctap2_1",
      transport: "usb",
      hasResidentKey: true,
      hasUserVerification: true,
      hasPrf: true,
      isUserVerified: true,
      automaticPresenceSimulation: true,
    },
  });
  await openSettings();
  await page.getByRole("button", { name: "Add A Security Key" }).click();
  await page.getByLabel("Name Of The Security Key").fill("Test Key");
  await page.getByRole("button", { name: "Add", exact: true }).click();
  await page.getByText("Security Key · Test Key").waitFor();

  await page.reload();
  await unlock("Security Key");
  assert.deepEqual(await readPages(), plain);

  await openSettings();
  await page.getByRole("button", { name: "Remove Test Key" }).click();
  await page.getByText("Security Key · Test Key").waitFor({ state: "detached" });
  await page.getByRole("button", { name: "Close" }).click();
});

test("a server that says that a way to unlock is gone cannot keep it", async () => {
  const place = `morpheus.vault.${username}`;
  const epoch = await page.evaluate((place) => localStorage.getItem(place), place);
  const isVault = (url: URL) => url.pathname === "/api/auth/vault";
  await page.route(isVault, (route) =>
    route.request().method() === "PATCH" ? route.fulfill({ status: 204 }) : route.continue(),
  );
  await openSettings();
  await page.getByRole("button", { name: "Add A Security Key" }).click();
  await page.getByLabel("Name Of The Security Key").fill("Lost Key");
  await page.getByRole("button", { name: "Add", exact: true }).click();
  await page.getByText("earlier state of the encryption").waitFor();
  await page.reload();
  await page.getByText("earlier state of the encryption").waitFor();
  assert.equal(await page.locator("nav").count(), 0);

  // The other tests go on with the honest server.
  await page.unroute(isVault);
  await page.evaluate(([place, epoch]) => localStorage.setItem(place, epoch), [
    place,
    epoch ?? "",
  ] as const);
  await page.reload();
  await unlock("Recovery Key", recoveryKey);
  await page.locator("nav").waitFor();
});

test("an export has everything in plain text", async () => {
  await openSettings();
  const downloads = page.waitForEvent("download");
  await page.getByRole("tab", { name: "Data" }).click();
  await page.getByRole("button", { name: "Download Everything" }).click();
  const file = await readFile(await (await downloads).path(), "utf8");
  const lines = file.trimEnd().split("\n");
  assert.ok(lines.every((line) => !line.includes('"sealed"')));
  assert.ok(file.includes("slept through the storm"));
  const response = await fetch(`${SERVER}/api/v1/export`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  const sealed = await response.text();
  assert.equal(sealed.trimEnd().split("\n").length, lines.length);
  assert.ok(!sealed.includes("storm") && !sealed.includes("epochs"));
  await page.getByRole("button", { name: "Close" }).click();
});

test("another key locks the page, and without encryption the server answers again", async () => {
  recoveryKey = await changeEncryption("replace");
  await visit("/trends");
  await unlock("Recovery Key", recoveryKey);
  assert.deepEqual(await readPages(), plain);

  await changeEncryption("off");
  await visit("/trends");
  assert.deepEqual(await readPages(), plain);
  await openSettings();
  await page.getByText("Off. The server can read your nights.").waitFor();
  assert.deepEqual(problems, []);
});
