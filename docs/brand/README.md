# Morpheus Brand Kit

The brand for **Morpheus**, the sleep tracker for your homelab.

The logo is **Crescent Z**: a moonlight crescent with a small dawn-coral z drifting off it, on a dusk blue rounded square.

## What's Inside

- `logo/svg` and `logo/png`: every form of the logo.
  - `morpheus-icon`: the mark on its dusk blue tile, the default. `-on-dark` is for very dark backgrounds, `-light` is the light tile for light surfaces.
  - `morpheus-lockup`: icon plus wordmark. Use this wherever there is room. `-white` is for dark backgrounds.
  - `morpheus-wordmark`: "Morpheus" alone, in Inter Display Bold converted to outlines (no font needed). `-white` is for dark backgrounds.
  - `morpheus-monochrome`: one colour on transparent, for themed icons, pinned tabs and print. `-white` is for dark backgrounds.
- `icons`: PNGs from 16 to 1024 px (`icon-*`) and on the light tile (`icon-light-*`), `favicon.ico` (16, 32, 48), `favicon.svg` and `favicon-dark.svg`, `apple-touch-icon-180.png`, `android-chrome-192.png` and `-512.png`, `maskable-192.png` and `-512.png`, `monochrome-432.png`, and a `site.webmanifest`.
- `social`: `github-avatar-500` and `banner-1280x640` (repo social preview, README header), plus a dark banner.
- `colors`: `palette.css` (CSS variables as light-dark() pairs), `tokens.json`, `palette.svg` and `palette.png`.

## Quick Use

Repo social preview: Settings, General, Social preview, upload `social/banner-1280x640.png`.

README header (paths assume the kit sits in `docs/brand/`):

```html
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/logo/svg/morpheus-lockup-white.svg">
    <img alt="Morpheus" src="docs/brand/logo/svg/morpheus-lockup.svg" width="280">
  </picture>
</p>
```

Website `<head>`:

```html
<link rel="icon" href="/favicon.ico" sizes="any">
<link rel="icon" href="/favicon.svg" type="image/svg+xml">
<link rel="apple-touch-icon" href="/apple-touch-icon-180.png">
<link rel="manifest" href="/site.webmanifest">
```

## Colours

Contrast is WCAG 2.x, against the canvas for text tokens and against accent-strong for on-accent.

| Token | Light | Dark | Use | Contrast |
| --- | --- | --- | --- | --- |
| canvas | #F4F3F8 | #0F1220 | Page background | |
| surface | #FFFFFF | #181C30 | Cards, sheets, panels | |
| line | #DEDDEA | #2C3150 | Dividers, chart grid | |
| fg | #1B2445 | #F1EEF6 | Body text, titles | 13.7 / 16.2 |
| muted | #565D7A | #A9ADC6 | Secondary text | 5.9 / 8.4 |
| accent | #F29E8E | #F29E8E | Wake markers, highlights (shapes only) | |
| accent-strong | #23305E | #F29E8E | Primary button fill | |
| on-accent | #FFFFFF | #0F1220 | Text on accent-strong | 12.7 / 8.9 |
| accent-text | #3A4A8C | #F5B3A6 | Links, active tab | 7.5 / 10.5 |
| deep | #3A4A8C | #7D8DD6 | Deep sleep in charts (shapes only) | |
| ok | #3F7350 | #8CC0A3 | Goal met | 5.0 / 9.0 |

## Fonts

Nunito for headings and Inter for body text. The wordmark is Inter Display Bold, already outlined. All are under the SIL Open Font License; ship them as local `woff2` files in the app rather than loading them from a font service.

## Rules

- Clear space around the icon is at least a quarter of its width.
- Smallest sizes: icon 16 px (use the favicon files at 32 px and below), lockup 120 px wide.
- Only the z is coral. Don't add stars, more z letters or a face to the moon, and don't animate the logo file.
- In text, write "Morpheus" with a capital M.
- Use the files as they are: no stretching, rotating, outlines, shadows or gradients.
- On dark backgrounds use the on-dark icon and the `-white` lockup and wordmark.

## Trademark

The Morpheus™ name and logo are trademarks of this project. The repository's license does not cover them or the image files in this folder, and nobody may use them for another project. See [TRADEMARKS.md](../../TRADEMARKS.md).
