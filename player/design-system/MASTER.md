# Bidhata Player – design system

Matches the Bidhata launcher, Settings and FM Radio (same tokens). Chosen with ui-ux-pro-max:
style "Dark Mode (OLED)" (deep black, high contrast, low white emission, power-efficient);
its suggested indigo/green palette and web fonts were rejected for brand consistency.

## Tokens (res/values/colors.xml)
| token | value | use | contrast |
|---|---|---|---|
| bg | #121212 | window | – |
| surface | #1C1C1E | rows, sheets | – |
| surface_hi | #26262A | pressed / selected row | – |
| text | #ECECEC | primary text | 15.9:1 on bg, 14.4:1 on surface |
| text_dim | #8E8E93 | secondary text | 5.8:1 on bg, 5.2:1 on surface |
| accent | #F0841E | now playing, progress, active tab | 7.2:1 on bg |

## Type
System fonts only (Android 6): serif for screen titles (as the launcher), sans for everything else.
Title 26sp serif · row title 15sp · row subtitle 12–13sp dim · now-playing title 20sp, artist 14sp dim.

## Shape, spacing, motion
- Rows: 18dp rounded tile (`tile_bg`, ripple #33F0841E), press = 0.965 sink in 90 ms (render thread).
- 4/8 dp rhythm: page padding 16dp, row padding 12–14dp, gaps 8dp.
- Touch targets ≥ 48dp; transport play button 64dp.
- Motion subtle: 150–300 ms; no looping animations (battery, Mali-400).

## Navigation (the Q5 may have no Back key)
- Every screen except the Library has an on-screen back arrow (`Pages.header`, 48dp, top-left).
- Every dialog has an explicit Close/Cancel button and leaves room around it, so a tap outside
  closes it too (`setCanceledOnTouchOutside(true)`). Nothing full-screen without a way out.

## Icons
Filled 16-unit vectors, one colour, same family as the launcher (`ic_play`, `ic_next`…).
Every icon-only control has a contentDescription.

## Battery rules (part of the design)
- No timers while paused; UI updates only while visible; covers decoded at display size and cached.
