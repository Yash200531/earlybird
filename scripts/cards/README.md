# Message header cards and the bot's look

Every bot message that isn't a job alert opens with a header card above the text (issue #20). Alerts use the
company's logo card instead (see `scripts/logos/`). Cards are 1200×600 PNGs in `src/main/resources/static/cards/`,
served at `/cards/<name>.png`.

To regenerate them after changing a title, subtitle or icon:

```bash
java -Djava.awt.headless=true scripts/cards/OnboardingCards.java src/main/resources/static/cards
```

## The look (issue #47)

- **Palette:**
  - navy night, from `#10172E` at the top to `#1F2A4C` at the bottom;
  - cloud grey for headings (`#EEF1F6`) and subtitles (`#A9B3C8`);
  - alpenglow pink for accents (`#F29CB0`), the pink light on mountain peaks at dawn.
- **Scene:** every card is a dawn sky. The navy warms to a pink glow low on the right, where the sun rises behind
  two soft ridges.
- **Glass:** each card's content sits on a pane of frosted glass. Behind the pane the scene is blurred and lightly
  smoked, so text stays crisp. The pane has a faint white veil, a sheen on its upper half and a hairline edge.
- **Logo:** a bird crossing the sun as it rises behind two snowy peaks, the snow on their sunward faces lit pink.
  - The full logo, used on the profile photo and the welcome pictures, mirrors the peaks and the sun in a still lake.
    The reflection breaks into ripples that grow thinner, fainter and narrower with depth. The bird stays in the sky.
  - The cards' brand row uses the compact mark, without the lake, which would only be noise at that size.
  - Pictures whose logo has a sun leave the scenery's sun out: one sun per picture.
  - `--logo=a` draws the alternative: a bird crossing a sun that rises out of the water, its reflection breaking into
    pink ripples.
  - The logo, icons and scenery are all drawn in code, so there's no third-party artwork to license.
- **Cards:** each title is the question or the point itself ("Which roles?", "Where can you work?"), with one line
  under it, so the card reads on its own.
  - The message text below a card doesn't repeat it. It says what to do, and during setup the answers so far.
  - The five setup steps add a progress bar.
  - The welcome card shows the three promises: matched to you, within minutes, free.
- **Fonts:** the script uses Segoe UI and Segoe UI Semibold, like the logo cards, so run it on Windows.
- **Caching:** Telegram caches each preview URL. After changing cards, bump `Cards.VERSION` so users see the new ones.

## The bot's profile

What people see before they press Start (issue #41). A second argument also renders the bot's profile photo and the
picture for an empty chat, from the same logo as the cards:

```bash
java -Djava.awt.headless=true scripts/cards/OnboardingCards.java src/main/resources/static/cards docs/brand
```

| What | Where it comes from | How it's applied |
|---|---|---|
| Profile photo | `docs/brand/avatar.jpg` (640×640 JPEG) | `python -I scripts/cards/set_bot_photo.py <env file> docs/brand/avatar.jpg`. It reads only `TELEGRAM_BOT_TOKEN` from the env file, and replaces the bot's current photo. Run it when the photo changes. |
| Empty-chat picture | `docs/brand/description.png` (1280×720) | In @BotFather: `/mybots` → the bot → Edit Bot → Edit Description Picture. The Bot API can't set it. |
| Short description, description | `Texts.botShortDescription()` and `Texts.botDescription()` | The app publishes them at startup with the command menu, only when they differ from Telegram's copy. Limits: 120 and 512 characters of plain text, which `BotProfileTest` checks. |

The description only shows in an empty chat. To see it on a bot you've already used, delete the chat and open the
bot again.

## The website's icons

The browser tab and phone home-screen icons (issue #60), from the same logo. `--icons=` writes them straight into the
app's static files:

```bash
java -Djava.awt.headless=true scripts/cards/OnboardingCards.java src/main/resources/static/cards --icons=src/main/resources/static
```

| File | What's in it |
|---|---|
| `favicon.ico` | 16, 32 and 48 px PNGs: the pink sun with the navy bird crossing it, on a rounded navy tile. The peaks are left out, since at 16 px they'd be a smudge, and the 16 px bird is drawn wider so its wings stay visible. |
| `apple-touch-icon.png` | 180 px: the full mark on the night sky. Phones round the corners themselves. |

Both together are about 7 KB. They sit at the fixed addresses browsers ask for, so they can't carry `?v=`, and the
app caches them for a week. Before this, `/favicon.ico` answered 404, and the Netlify proxy showed Netlify's own icon
in the tab.
