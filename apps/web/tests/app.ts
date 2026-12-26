/** The app in a browser, for the tests. */

import assert from "node:assert/strict";
import { setTimeout as delay } from "node:timers/promises";
import { type Browser, chromium, type Page } from "playwright-core";
import { PASSWORD } from "#tests/demo.ts";

export const SERVER = process.env.SERVER_URL ?? "http://localhost:3000";

export function launch(): Promise<Browser> {
  const executablePath = process.env.CHROMIUM_PATH;
  return chromium.launch(executablePath ? { executablePath } : { channel: "chrome" });
}

export async function signIn(page: Page, username: string) {
  await page.goto("/");
  await page.getByLabel("Username").fill(username);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign In" }).click();
  await page.locator("nav").waitFor();
}

export async function keptKeyCount(tab: Page): Promise<number> {
  return tab.evaluate(async () => {
    const db = await new Promise<IDBDatabase>((resolve, reject) => {
      const open = indexedDB.open("rsauth");
      open.onsuccess = () => resolve(open.result);
      open.onerror = () => reject(open.error);
    });
    try {
      if (!db.objectStoreNames.contains("kept")) return 0;
      return await new Promise<number>((resolve, reject) => {
        const get = db.transaction("kept").objectStore("kept").getAll();
        get.onsuccess = () => resolve(get.result.filter((entry) => entry.sealed).length);
        get.onerror = () => reject(get.error);
      });
    } finally {
      db.close();
    }
  });
}

/** Waits for the browser to finish deleting the key after sign-out or startup. */
export async function assertNoKeptKey(tab: Page): Promise<void> {
  const deadline = performance.now() + 5000;
  let count = await keptKeyCount(tab);
  while (count > 0 && performance.now() < deadline) {
    await delay(50);
    count = await keptKeyCount(tab);
  }
  assert.equal(count, 0, "The browser still has a kept key.");
}
