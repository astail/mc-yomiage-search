# YomiageSearch

[日本語](README.md) | **English**

A Paper plugin that lets players **search items by voice** in Creative mode.
Run `/ys`, click the link to open a voice search page in your browser, and say an item name. A chest containing the results opens in-game, and you click an item to take it.

## Why

- Java Edition has **no official voice input** (the Narrator only reads text aloud), and no existing mod does voice search in the Creative inventory (as of 2026-10).
- The Creative search box runs entirely on the client, so **a server cannot fill it in**.
- To work with the vanilla client, the browser does the speech recognition (Web Speech API). The plugin receives the text through a built-in HTTP server, searches item names, and opens the results in a **chest GUI** (not the Creative search box itself). **Players install nothing.**

## Requirements

| Item | Version |
| --- | --- |
| Server | Paper **26.2** (experimental) |
| Java | **25** |
| Client | **Vanilla** (no mods) |
| Browser | One that supports speech recognition (Chrome / Edge / Safari). Firefox has text search only. |

On first start, the server downloads two things:

- The localized item names (`ja_jp.json` by default), from Mojang's official asset server. They are cached in `plugins/YomiageSearch/lang/`.
- [Kuromoji](https://github.com/atilika/kuromoji) (Apache 2.0), for kana readings. Paper fetches it from Maven Central through the `libraries` entry in `plugin.yml`.

With Chrome, speech audio is sent to Google's speech recognition service.

## Usage

1. Install the jar and make the page reachable (see **Publishing the page** below).
2. In Creative mode, run `/ys` and click **[🎤 音声検索を開く]** ("open voice search").
3. Press the 🎤 button (or Space) and say an item name.
4. A results chest opens in-game. Click an item to take 1, or shift-click to take a full stack.

Other commands: `/ys <text>` runs the same search with typed text, and `/ys reload` reloads the config (needs `yomiagesearch.manage`, default op).

Search accepts Japanese or English names and ignores hiragana/katakana and full-width/half-width differences. Kanji names also match their kana reading (たいまつ → 松明). Extra words around the name are fine, and close names are still suggested.

## Publishing the page (important)

Browsers allow microphone access only on **`https://` or `localhost`** pages. Set `public-url` to the page URL **as the player's browser sees it**:

- **Server and game on the same PC:** keep `http://localhost:8765`.
- **Remote server:** use an HTTPS URL. For example, run `tailscale serve --bg --https=443 http://localhost:8765`, or use a reverse proxy such as Caddy, or a Cloudflare Tunnel.

In Docker, also publish port `8765`.

## Config

```yaml
http:
  bind: 0.0.0.0
  port: 8765
public-url: "http://localhost:8765"
language: ja_jp
require-creative: true
token-ttl-minutes: 60
```

## Security

- Each `/ys` link carries a random per-player token (144 bits). Running `/ys` again replaces it, and it expires after the TTL or when the player logs out. Don't share your link.
- With `require-creative: true` (the default), players can search and take items only in Creative mode.

## Limitations

- The plugin cannot type into the Creative search box. That would need a client mod.
- The microphone needs HTTPS or localhost.
- Paper 26.2 is experimental, and API changes may require updates.

## Build

```bash
./deploy.sh   # or: mvn -B clean package  → target/YomiageSearch-1.0.0.jar
```

## License

MIT, see [LICENSE](LICENSE).
