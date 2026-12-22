/** The app in a browser, for the tests. */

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
