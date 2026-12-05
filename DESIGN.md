---
name: EVERME
description: 나를 이어가는 대화. A calm sage-green workspace for recording a life and asking about it within permission.
colors:
  garden-sage: "#4c7059"
  sprout-mist: "#eaf7ef"
  sidebar-sage-mid: "#42654f"
  sidebar-sage-deep: "#355441"
  sidebar-hover: "#3d5d49"
  sidebar-selected: "#2c4838"
  sidebar-pressed: "#233e30"
  soil-umber: "#705e4c"
  inference-blue-wash: "#edf2ff"
  inference-blue-ink: "#3d5a94"
  inference-blue-bar: "#7d97c9"
  info-blue-ink: "#496aa8"
  caution-amber-wash: "#fff6e7"
  caution-amber-ink: "#946015"
  caution-amber-edge: "#f1dcb6"
  alert-red: "#b83232"
  night-ink: "#17212b"
  moss-gray: "#526d5b"
  dew-line: "#e0e7e4"
  pale-leaf-surface: "#f7f9f8"
  meadow-tint: "#f0f8f3"
  meadow-tint-deep: "#e3f1e8"
  meadow-edge: "#dcebe1"
  track-gray: "#e8eee9"
  paper-white: "#ffffff"
typography:
  wordmark:
    fontFamily: "Trebuchet MS, Verdana, sans-serif"
    fontSize: "clamp(22px, 2.4vw, 32px)"
    fontWeight: 600
    lineHeight: 1.2
    letterSpacing: "1.5px"
  display:
    fontFamily: "Arial, Malgun Gothic, Apple SD Gothic Neo, sans-serif"
    fontSize: "40px"
    fontWeight: 700
    lineHeight: 1.4
  headline:
    fontFamily: "Arial, Malgun Gothic, Apple SD Gothic Neo, sans-serif"
    fontSize: "28px"
    fontWeight: 700
    lineHeight: 1.4
    letterSpacing: "-0.7px"
  title:
    fontFamily: "Arial, Malgun Gothic, Apple SD Gothic Neo, sans-serif"
    fontSize: "20px"
    fontWeight: 700
    lineHeight: 1.5
  title-small:
    fontFamily: "Arial, Malgun Gothic, Apple SD Gothic Neo, sans-serif"
    fontSize: "16px"
    fontWeight: 700
    lineHeight: 1.6
  body:
    fontFamily: "Arial, Malgun Gothic, Apple SD Gothic Neo, sans-serif"
    fontSize: "15px"
    fontWeight: 400
    lineHeight: 1.6
  body-small:
    fontFamily: "Arial, Malgun Gothic, Apple SD Gothic Neo, sans-serif"
    fontSize: "14px"
    fontWeight: 400
    lineHeight: 1.6
  label:
    fontFamily: "Arial, Malgun Gothic, Apple SD Gothic Neo, sans-serif"
    fontSize: "13px"
    fontWeight: 500
    lineHeight: 1.5
  caption:
    fontFamily: "Arial, Malgun Gothic, Apple SD Gothic Neo, sans-serif"
    fontSize: "12px"
    fontWeight: 400
    lineHeight: 1.5
rounded:
  hint: "4px"
  sm: "6px"
  badge: "7px"
  md: "8px"
  notice: "10px"
  lg: "12px"
  xl: "16px"
  bubble: "20px"
  composer: "38px"
  full: "999px"
spacing:
  xxs: "4px"
  xs: "8px"
  sm: "12px"
  md: "16px"
  lg: "20px"
  xl: "24px"
  xxl: "32px"
components:
  button-primary:
    backgroundColor: "{colors.garden-sage}"
    textColor: "{colors.paper-white}"
    typography: "{typography.body}"
    rounded: "{rounded.md}"
    padding: "10px 20px"
    height: "46px"
  button-primary-hover:
    backgroundColor: "color-mix(in srgb, #4c7059 85%, black)"
    textColor: "{colors.paper-white}"
  button-secondary:
    backgroundColor: "{colors.paper-white}"
    textColor: "{colors.garden-sage}"
    rounded: "{rounded.md}"
    padding: "10px 20px"
    height: "46px"
  button-secondary-hover:
    backgroundColor: "{colors.sprout-mist}"
    textColor: "{colors.garden-sage}"
  button-danger:
    backgroundColor: "{colors.alert-red}"
    textColor: "{colors.paper-white}"
    rounded: "{rounded.md}"
    padding: "10px 20px"
    height: "46px"
  input:
    backgroundColor: "{colors.paper-white}"
    textColor: "{colors.night-ink}"
    rounded: "{rounded.md}"
    padding: "0 16px"
    height: "50px"
  card:
    backgroundColor: "{colors.paper-white}"
    rounded: "{rounded.lg}"
    padding: "24px"
  notice:
    backgroundColor: "{colors.pale-leaf-surface}"
    textColor: "{colors.moss-gray}"
    rounded: "{rounded.notice}"
    padding: "20px 24px"
  badge:
    backgroundColor: "{colors.sprout-mist}"
    textColor: "{colors.garden-sage}"
    typography: "{typography.label}"
    rounded: "{rounded.badge}"
    padding: "4px 12px"
  badge-amber:
    backgroundColor: "{colors.caution-amber-wash}"
    textColor: "{colors.caution-amber-ink}"
    rounded: "{rounded.badge}"
    padding: "4px 12px"
  badge-blue:
    backgroundColor: "{colors.inference-blue-wash}"
    textColor: "{colors.info-blue-ink}"
    rounded: "{rounded.badge}"
    padding: "4px 12px"
  sidebar:
    backgroundColor: "{colors.garden-sage}"
    textColor: "{colors.sprout-mist}"
    padding: "24px 16px"
    width: "300px"
  sidebar-item-selected:
    backgroundColor: "{colors.sidebar-selected}"
    textColor: "{colors.sprout-mist}"
    rounded: "{rounded.md}"
    padding: "12px 16px"
    height: "48px"
  message-owner:
    backgroundColor: "{colors.sprout-mist}"
    textColor: "{colors.night-ink}"
    rounded: "{rounded.bubble}"
    padding: "12px 20px"
  message-answer:
    backgroundColor: "{colors.pale-leaf-surface}"
    textColor: "{colors.night-ink}"
    rounded: "{rounded.bubble}"
    padding: "12px 20px"
  claim-inference:
    backgroundColor: "{colors.inference-blue-wash}"
    textColor: "{colors.inference-blue-ink}"
    rounded: "{rounded.hint}"
    padding: "0 4px"
  chat-composer:
    backgroundColor: "{colors.paper-white}"
    rounded: "{rounded.composer}"
    padding: "12px"
    height: "76px"
  modal:
    backgroundColor: "{colors.paper-white}"
    rounded: "{rounded.xl}"
    padding: "32px"
    width: "560px"
---

# Design System: EVERME

## Overview

**Creative North Star: "The Tended Garden"**

EVERME holds someone's life one conversation at a time. The look is a garden that gets tended: one sage green covers every place you navigate and act, the workspace is white paper, and soft pale-green fills mark where content sits. Nothing competes for attention. The sprout-robot mascot is the only playful element, and it sits small in the sidebar and beside answers, never across the work area.

Density is moderate, and controls are plain and dependable. Buttons, fields and cards use ordinary shapes and roomy touch targets (46–50px tall), with one solid green action per view. The interface stays quiet so two kinds of reader can trust it: an owner, possibly older, recording their story by voice, and a family member reading answers about that person on a phone, often under stress.

Two accents carry meaning, not decoration. A muted blue marks what the AI inferred, as opposed to what was recorded. A warm amber marks caution: record conflicts, unsaved permission changes, pending states. Both are always paired with text, never shown as color alone.

**Key Characteristics:**
- One brand hue (sage green, #4c7059) for navigation, primary actions, focus and selection.
- A white workspace on pale-green tonal fills; 1px dew-gray borders instead of shadows.
- Fact vs. inference is a visual system: plain ink for recorded fact, a blue wash for AI inference.
- Soft but plain geometry: 8px controls, 12px cards, 20px chat bubbles, a fully rounded composer.
- A deep sage sidebar that switches between 사용자 모드 and 정보이용자 모드 and collapses to an icon rail.

## Colors

A single sage-green family carries the brand. Two semantic accents (inference blue and caution amber) sit on a quiet, cool-white neutral base.

### Primary
- **Garden Sage** (#4c7059): the brand. Primary buttons, the sidebar base, focus outlines, checkbox/radio/progress fill, scrollbar thumb, the mascot body, and selected outlines on suggested questions.
- **Sprout Mist** (#eaf7ef): the light partner of Garden Sage. Owner message bubbles, secondary-button hover, default badges, mascot backdrop, and all text and icons on the sidebar.
- **Sidebar Sage ramp** (#42654f → #355441): the vertical gradient that deepens the sidebar from Garden Sage toward its foot.
- **Sidebar states**: hover Fern Shade (#3d5d49), selected Deep Fern (#2c4838) with a 5px Sprout Mist bar on the left edge, pressed Forest Floor (#233e30).

### Secondary
- **Inference Blue** (wash #edf2ff, ink #3d5a94, bar #7d97c9): reserved for AI inference. Inferred sentences in answers get the wash behind ink text with a 4px radius; candidate-probability percentages use the ink, and their meter fill uses the bar color. **Info Blue** (#496aa8) is the text of the blue badge tone.

### Tertiary
- **Caution Amber** (wash #fff6e7, ink #946015, edge #f1dcb6): record conflicts (기록 충돌), unsaved-change rows in member management, pending badges, and warning notices.
- **Soil Umber** (#705e4c): unsaved permission-slider fill. It is chosen to match Garden Sage's lightness and saturation at an orange hue, so "changed" reads as a state of the same control, not an alarm.
- **Alert Red** (#b83232): destructive buttons only (delete, revoke).

### Neutral
- **Night Ink** (#17212b): all body text and headings. Its translucent forms tint the modal scrim (#17212b55) and every shadow.
- **Moss Gray** (#526d5b): secondary text, placeholders, table headers, captions, source superscripts and NOTE-type answer text. It is a green-gray, not a neutral gray.
- **Dew Line** (#e0e7e4): every 1px border and divider: cards, inputs, tables, panels, `hr`.
- **Pale Leaf Surface** (#f7f9f8): answer bubbles, notices, table header rows, evidence list items, suggested-question tiles.
- **Meadow Tint** (#f0f8f3, deeper #e3f1e8, edge #dcebe1): the auth screens' left brand panel, its eyebrow pill and its quote card border.
- **Track Gray** (#e8eee9): empty progress and meter tracks.
- **Paper White** (#ffffff): page background, cards, inputs, modals.

### Named Rules

**The One Sage Rule.** Garden Sage is the only hue that means "act" or "you are here." Blue and amber never appear on buttons or navigation.

**The Inference Is Blue Rule.** The inference-blue wash is used only for AI-inferred content and the candidate meters that come from it. Recorded fact stays plain Night Ink. Any new blue element dilutes what the blue wash means.

**The Never Color Alone Rule.** Every semantic color travels with words: inferred spans carry a screen-reader "(AI 추론)" suffix and a visible legend, and changed sliders carry "(저장하지 않은 변경)".

## Typography

**Display Font:** Arial (with Malgun Gothic, Apple SD Gothic Neo, sans-serif)
**Body Font:** the same stack
**Wordmark Font:** Trebuchet MS (with Verdana, sans-serif), used only for "EVERME" in the sidebar

**Character:** a system-font stack that picks the platform's Hangul face (Malgun Gothic on Windows, Apple SD Gothic Neo on Apple devices). Plain and legible on purpose; hierarchy comes from weight (700 for headings) and size, not from typeface contrast.

### Hierarchy
- **Display** (700, 40px, 1.4): the auth hero line ("오늘의 이야기가, 내일의 나를 이어줍니다."). Not used inside the app.
- **Headline** (700, 28px, 1.4, -0.7px): page `h1`. Modal titles use 24px (21px under 760px).
- **Title** (700, 20px, 1.5): section `h2`, card headings.
- **Title Small** (700, 16px): `h3` subsections.
- **Body** (400, 15px, 1.6): the default for everything. Chat bubbles open the line-height to 1.8. Lines in the conversation column run at most 800px wide.
- **Body Small** (400, 14px): field labels, table cells, sidebar history items, notice body.
- **Label** (500, 13px): table headers, badges, conflict cards, compact meta.
- **Caption** (400, 12px): legends, uncertainty notes, the mode line in the sidebar, `small`.

### Named Rules

**The Weight Not Face Rule.** Hierarchy comes from 700 vs. 400 and from size steps. Don't introduce a second text typeface; the Trebuchet wordmark is the only exception.

**The Readable Floor Rule.** Body copy stays at 15px or larger. New text never goes below 12px. The 10–11px source superscripts and collapsed-rail labels are existing exceptions, not precedent.

## Layout

A two-column app shell: a sticky, full-height sidebar (300px; 212px under 1100px; an 80px icon rail when collapsed) next to a fluid workspace. Under 760px the sidebar stacks on top as a wrapping row of compact links, capped at 38dvh on chat pages.

- **Breakpoints:** 480px (small phones), 760px (mobile layout), 1100px (narrow desktop: narrower sidebar, evidence panel becomes an overlay drawer), 1600px (wide).
- **Chat:** the page locks to 100dvh. Messages sit in a centered column, max 800px wide, 32px apart. Owner bubbles align right at up to 85% width (95% on mobile). Answers align left behind a 56px mascot avatar. The composer pins to the bottom of the same column. On desktop the evidence panel (응답 근거) opens as a resizable right column with a left border.
- **Content pages:** cards stack with 24px vertical margins and 24px padding (20px on mobile). Forms use 22px between fields.
- **Auth:** a split screen. A Meadow Tint brand panel on the left (44px × 56px padding) and the form on the right. The brand panel's quote card hides under 760px.
- **Rhythm:** spacing comes from a 4px base, mostly in steps of 8, 12, 16, 20, 24 and 32px.

## Elevation & Depth

The system is flat. Surfaces sit on the page and separate through 1px Dew Line borders and tonal fills (Paper White → Pale Leaf Surface → Sprout Mist), never through shadow. Shadow appears only on things that float above the page, and it is always tinted with Night Ink, not black.

### Shadow Vocabulary
- **Modal** (`box-shadow: 0 20px 70px #17212b30`): dialogs and the right-side drawer, over a #17212b55 scrim.
- **Toast** (`box-shadow: 0 8px 24px #17212b25`): the green save-confirmation toast in settings.
- **Popover** (`box-shadow: 0 8px 32px #17212b20`): the sidebar profile menu.
- **Composer** (`box-shadow: 0 7px 22px #17212b14`): the chat input bar, which floats over the scrolling conversation.
- **Floating control** (`box-shadow: 0 4px 16px #17212b22`): the scroll-to-latest button.
- **Context menu** (`box-shadow: 0 6px 16px #00000008`): the conversation history item menu.

### Named Rules

**The Only Floaters Cast Shadows Rule.** If an element scrolls with the page, it gets no shadow. Cards, bubbles, notices and tables stay flat with borders or fills.

## Shapes

Soft corners, plain silhouettes. Radius grows with an element's size and with how conversational it is:

- 4px on inline inference highlights.
- 6–8px on controls: buttons, inputs, selects, sidebar items, icon buttons.
- 10px on notices and toasts; 12px on cards, evidence items and popovers.
- 16px on modals and suggested-question tiles.
- 20px on chat bubbles. Answer bubbles tuck the top-left corner to 2px and add a small rotated-square tail toward the avatar.
- 38px on the composer pill; full rounding on avatars, the new-conversation "+", meters and the selected-item bar.

Borders are always 1px. There are no clipped or angled corners, and no decorative strokes.

## Components

### Buttons
Plain and dependable: a solid block of color, a short label, nothing else.
- **Shape:** gently rounded (8px), at least 46px tall, padding 10px 20px, 15px semibold text, icon gap 8px.
- **Primary:** Garden Sage fill, white text. One per view.
- **Hover / Focus:** hover darkens the fill to 85% sage mixed with black over 150ms. Focus shows a 2px Garden Sage outline offset 4px (Sprout Mist on the sidebar).
- **Secondary:** white fill, 1px Dew Line border, Garden Sage text; hover fills Sprout Mist.
- **Danger:** Alert Red fill, white text, only for irreversible actions.
- **Icon buttons:** 32–36px squares with 8px radius, Moss Gray icons that turn Garden Sage on a Sprout Mist hover.

### Chips / Badges
- **Style:** 7px radius, 4px 12px padding, 13px text, no border.
- **Tones:** default Sprout Mist/Garden Sage; amber (Caution wash/ink) for pending or attention; blue (Inference wash/Info Blue) for informational states.

### Cards / Containers
- **Corner Style:** 12px.
- **Background:** Paper White.
- **Shadow Strategy:** none (see Elevation & Depth).
- **Border:** 1px Dew Line.
- **Internal Padding:** 24px (20px under 760px); `h2` inside gets 24px below it.
- **Notice:** a borderless Pale Leaf Surface panel (10px radius, 20px 24px padding) with a Garden Sage ⓘ, a semibold title and 14px Moss Gray body. The amber variant adds a 1px Caution edge and amber ink.

### Inputs / Fields
- **Style:** 50px tall, Paper White, 1px Dew Line border, 8px radius, 16px horizontal padding, Moss Gray placeholder. The label sits 12px above the field in 14px text.
- **Focus:** inputs suppress the browser outline; the chat composer shows focus with a Garden Sage border and a 2px ring.
- **Error:** red text below the field with `role="alert"`, linked through `aria-describedby`.
- **Checkbox / radio:** native controls at 19px, tinted Garden Sage.

### Navigation
- **Sidebar:** a Garden Sage gradient with Sprout Mist text and icons. Items are 48px tall with 8px radius, 20px icons and a 14px gap, in bold text. The selected item gets Deep Fern plus a 5px Sprout Mist bar on its left edge.
- **Mode switch:** a block link under the logo (내 이야기 기록하기 / AI 대변인에게 묻기). The current mode is spelled out above it in 12px text.
- **Chat history:** opens under the AI chat item as 32px rows of 14px text, grouped by 지난주/지난달/오래전. Each row's ⋯ menu shows on hover or focus, and always shows on touch devices.
- **Collapsed:** an 80px icon rail with 11px labels under the icons. On mobile it becomes a wrapping row.

### Conversation (signature component)
- **Owner bubble:** Sprout Mist, 20px radius, 12px 20px padding, right-aligned, line-height 1.8. Copy and edit icon buttons sit under it.
- **Answer bubble:** Pale Leaf Surface with a tucked corner and tail, next to the mascot avatar (thinking pose while streaming). Inferred sentences sit in an Inference Blue wash, with source numbers as `[1,2]` superscripts in Moss Gray. A caption legend (일반 글씨: 기록된 사실 · 파란 배경: AI 추론) and an uncertainty note follow.
- **Candidate meters:** a bordered Pale Leaf card. Each candidate has its percentage in Inference Blue ink above a 6px meter filled with the blue bar color, followed by a caption saying the numbers are AI estimates, not statistics.
- **Evidence panel (응답 근거):** a right column (an overlay drawer under 1100px). Evidence items are Pale Leaf Surface tiles; conflict items are amber cards titled 기록 충돌.
- **Composer:** a white pill 76px tall with 38px radius and the composer shadow. It holds text input, mic and send controls, and is centered at max 800px.

### Mascot
The sprout-robot draws in Garden Sage on a Sprout Mist circle. It blinks, glances and laughs at random intervals of 3–5s; while thinking, a thought cloud bobs over 3.2s. All motion stops under `prefers-reduced-motion` and while the tab is hidden. It appears at 36px in the sidebar and at 40–56px as the answer avatar.

## Do's and Don'ts

### Do:
- **Do** use Garden Sage (#4c7059) for every primary action, selection and focus state, and keep it to one solid green button per view.
- **Do** mark every AI-inferred sentence with the Inference Blue wash (#edf2ff behind #3d5a94) and pair it with the visible legend and the "(AI 추론)" screen-reader text.
- **Do** separate surfaces with 1px Dew Line (#e0e7e4) borders or Pale Leaf (#f7f9f8) fills.
- **Do** keep touch targets at least 46px tall for buttons and 50px for inputs, and keep body text at 15px.
- **Do** use Caution Amber for conflicts and unsaved changes, and Soil Umber (#705e4c) for a changed-but-unsaved slider.
- **Do** tint every shadow and scrim with Night Ink (#17212b), not black.
- **Do** respect `prefers-reduced-motion` for any mascot or decorative motion.

### Don't:
- **Don't** put a shadow on anything that scrolls with the page: cards, bubbles, notices and tables stay flat.
- **Don't** use blue for anything except inference and informational badges, and never for buttons or links.
- **Don't** convey fact vs. inference, changed state or warning by color alone.
- **Don't** add a second text typeface or set new text below 12px.
- **Don't** enlarge the mascot into hero illustration inside the app, or let it animate when reduced motion is requested.
- **Don't** use Alert Red (#b83232) for warnings. It is only for destructive actions.
