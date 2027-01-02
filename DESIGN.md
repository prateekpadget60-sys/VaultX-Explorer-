# FilePitara design system

The idea: a pitara, the box that treasures are kept in, with the dial of a vault door as its lock. The app icon shows both. Storage is a dial with ticks, the same dial frames every empty screen, and one deep green card holds the number people open the app for. Everything else stays quiet.

Tokens have three levels: raw colours (`Palette`, private in `ui/Theme.kt`), roles (`MaterialTheme.colorScheme` and `LocalHero`), and components. Screens use roles and components, never raw colours.

## Colour roles

| Role | Light | Dark | Used for |
|---|---|---|---|
| `surface` | `#F1F5F3` | `#0E1513` | Screen background, top bar |
| `surfaceContainerLow` | `#FFFFFF` | `#18211E` | Cards and list rows |
| `surfaceContainer` | `#E6EDEA` | `#1E2825` | Selection bar, bottom panels |
| `surfaceVariant` | `#EDF2EF` | `#25302C` | Tile behind a file icon, bar track |
| `primary` | `#0F6B55` | `#6FDCB9` | Buttons, the tick on a selected file |
| `primaryContainer`, `secondaryContainer` | `#C9EBDF` | `#1D4A3D` | Folder tiles, selected rows |
| `onSurfaceVariant` | `#53605B` | `#A9B7B1` | Second line of text, at least 4.5:1 on every surface above |
| `error` | `#B3261E` | `#FFB4AB` | Deleting for good, 3 days or less left in the trash |
| `LocalHero.container` | `#10372E` | `#143229` | The phone storage card only |

## File types

Colour belongs to the type of file, never to its rank. Order and colours pass the checks for colour-blind readers on their own background.

| Type | On the storage card and Home tiles (`dialColor`) | Bars on a normal card (`color`), light / dark | List icons in light mode (`iconColor`) |
|---|---|---|---|
| Photos | `#338CED` | `#257DE0` / `#338CED` | `#257DE0` |
| Videos | `#E76624` | `#F47230` / `#E76624` | `#CF3F0A` |
| Audio | `#00A888` | `#00B894` / `#00A888` | `#00876E` |
| Documents | `#D28E05` | `#F2A600` / `#D28E05` | `#A06E00` |
| Everything else | `LocalHero.rest` | `outline` | `outline` |

The lighter bar colours are under 3:1 on white, so a bar always has names and sizes in text below it.

## Type and shape

Figtree in four weights: bold for numbers and headlines, semibold for titles, medium for file names, regular for the rest. Scripts it lacks fall back to the phone's font.

Corners: 12 dp thumbnails, 16 dp buttons in panels, 20 dp cards, 28 dp storage card and dialogs. Rows in a group have 20 dp outside and 4 dp between rows. A selected row gets 20 dp all around.

## Components

| Component | File | Use it for |
|---|---|---|
| `StorageDial` | `Charts.kt` | How full the phone is. Its legend, with sizes, is on the same card. |
| `StorageBar`, `TypeBreakdown` | `Charts.kt` | Memory cards; what an app's files take up |
| `DaysRing` | `Charts.kt` | Time left in the trash. Always next to the number of days in words. |
| `DialBadge`, `EmptyState` | `Charts.kt`, `Components.kt` | Empty, locked and scanning screens |
| `SummaryCard` | `Components.kt` | The one number that matters, at the top of a list |
| `ItemRow` with `Place` | `Components.kt` | Rows. `Place` says where in its group a row is. |
| `KindTile` | `remote/RemoteLook.kt` | A server, a computer or cloud storage. Clouds share one icon, no brand logos. |
| `SettingRow` | `SettingsScreen.kt` | A line of settings: a title, one line on what it does, and a switch or an arrow |
| `SearchBox` | `SearchScreen.kt` | The way into search, on Home. Looks like a text field but opens the search screen. |
| Filter chips with a menu | `SearchScreen.kt` | Type, date and size. A chip in use shows its value in place of its name. |
| `SwappingBar`, `SlidingPanel` | `Components.kt`, `Motion.kt` | Top bars that change; bottom panels that come and go |

With text at 130% or more (`isTextLarge()`), side-by-side layouts stack and the top bar drops its icon.

## On a PC or TV

`assets/web/app.css` repeats the colour roles above as CSS variables, so change both together. The door page is the storage dial again: its ticks light up as the code is typed. Everything can be reached with the arrow keys of a remote, with a focus ring of 3 px, or 5 px on a TV.

## Motion

| Token | Length | Use |
|---|---|---|
| `Motion.QUICK` | 150 ms | Bars trading places, anything leaving |
| `Motion.STANDARD` | 300 ms | Panels, content arriving |
| `Motion.SCREEN` | 320 ms | One screen sliding over another |
| `Motion.CHART` | 900 ms | A chart filling up, the first time only |
| `MaterialTheme.motionScheme` | springs | Whatever answers a finger: press, select |

- A deeper screen slides in over the last one, which moves aside a little and dims. The Back button slides it off again. Neither screen fades, so nothing blank shows in between.
- Swiping back moves with the finger: the screen shrinks and leaves away from the edge that was swiped, over the screen below.
- Home stays built while other screens cover it (`KeptScreenHost`), so going back to it starts at once. Covered, it is not drawn, touchable or read out.
- `Modifier.appear` plays once per screen, not when coming back.
- What slides away ignores taps, screens included, so a double tap can't act twice.
- Locking the vault is not animated. Its files must be gone at once.
- Nothing heavy happens during a slide. Screens read what they load with `collectWhenStill()`, which holds back new content until the slide is over.
- Charts read their animated values only while drawing, so a chart that fills up does not rebuild its card for every frame.
- `app/src/main/baseline-prof.txt` lets Android compile the app ahead of time.
- All of it is Compose animation, so the phone's "Remove animations" setting turns it off.
