# <img src="metadata/en-US/icon.png" width="42"/> Keyboard

A private on-screen keyboard for Android: Polish, English (US) and German layouts, suggestions and autocorrect from dictionaries on the phone, missing Polish letters added, context-aware suggestions, next-word suggestions from day one, glide typing, learned words, dictionaries from files, emoji with search, clipboard history, voice input through a voice keyboard, a space bar trackpad, an editing panel, one-handed mode, password manager suggestions in the strip, backup, and no Internet access.

**Current version**: v0.3.0

Source code and releases: [git.hnet.sh/hkr/keyboard](https://git.hnet.sh/hkr/keyboard)

Bug reports and feature requests: [github.com/legal-hkr/keyboard](https://github.com/legal-hkr/keyboard/issues)

## Overview

The keyboard keeps everything on the phone. Its dictionaries are bundled with the app, the words it learns and the clipboard history stay in the phone’s protected storage, and it has no access to the Internet, so nothing you type ever leaves the phone. In password fields, incognito tabs and other fields that ask for it, it learns nothing and shows this on the space bar. No account, no ads, no analytics.

## Screenshots

<img src="metadata/en-US/images/phoneScreenshots/1.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/2.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/3.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/4.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/5.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/6.png" width="200"/>

## Features

### Languages

- **Layouts**: Polish (QWERTY with Polish letters on a long press), English (US) and German (QWERTZ)
- **Together with the phone’s language**: A second language alongside the phone’s, with suggestions and corrections in both and both languages’ letters on a long press
- **Switching**: Android’s own button below the keys switches between your languages; the language is remembered for each app
- **Dictionaries from files**: A `.dict` file or a word list (with or without frequencies) for a language without a bundled dictionary

### Suggestions and corrections

- **Suggestions**: Three suggestions as you type, with the correction marked; autocorrect only when the keyboard is confident, undone with Delete and not repeated
- **Polish letters**: Missing ones added when only one word fits (“zolw” becomes “żółw”), with capitals where the word needs them (“warszawa” becomes “Warszawa”)
- **Context**: The previous word ranks the suggestions and decides between words such as “lets” and “let’s”, even after the next word settles it (“lets go” becomes “let’s go”); next-word suggestions from the dictionaries’ word pairs from day one, with your own pairs first
- **Learning**: A word you type twice is learned, or right away when you undo its correction; the word pairs you type become next-word suggestions
- **Learned words**: Search, add, edit and remove them, or forget them all

### Glide typing

- **Gliding**: Slide a finger from letter to letter and lift to enter the word with a space; works with the dictionaries and your learned words, and takes the previous word into account
- **While you glide**: A trail follows your finger, and the strip shows the word the keyboard recognizes
- **After a glide**: Two alternatives in the strip, swapped in with a tap; tapping the word keeps it; Delete removes the whole word
- **Capitals**: At the start of a sentence, or from Shift: a glide that starts on Shift capitalizes the first letter you slide to
- **Everywhere you type**: Also in address bars and search fields that ask for no suggestions; never in password fields

### Emoji and the clipboard

- **Emoji**: A panel with categories and recent emoji, scrolling sideways; one skin tone for all, chosen by holding an emoji; search in the languages of your list (“heart”, “serce”)
- **Emoji key**: In place of the comma, and Emoji in Android’s language switch; both can be turned off
- **Clipboard history**: What you copy, newest first, pinned items kept until you delete them, the rest for a time you choose; sensitive copies and copies from password and incognito fields are never kept
- **Copied text**: Offered in the strip for a minute after you copy it, to paste with a tap
- **Voice input**: Hands over to a voice keyboard on the phone, if one is installed; not in password or incognito fields

### Typing

- **Keys**: Key preview, long-press characters, digits on the top row, a number row, automatic capitals and a period after a double space
- **Symbols and keypads**: Two pages of symbols, and keypads for numbers, phone numbers, dates and PINs, depending on the field
- **Trackpad**: Hold or slide the space bar to move the cursor; a second finger selects text
- **Editing panel**: Select, select all, copy, cut, paste, and move the cursor, including to the start and end of a line or of the text
- **Sizes**: Three heights, with key labels scaled to match, one-handed mode on either side, a split keyboard on large screens
- **Password managers**: Their suggestions in the strip while the field is empty
- **Physical keyboards**: Only the strip is shown; Alt+K brings the keys back

### Settings

- **Typing**: Autocorrect, automatic capitals, double space, suggestions, next-word suggestions, learning new words, glide typing and its trail, key preview, number row, long-press characters and the long-press delay
- **Appearance**: Height, one-handed side and the split keyboard, with a live preview
- **Vibration and sound**: Off, system, light or strong vibration, and the key sound
- **Clipboard**: Turning the history on or off, how long items are kept, and clearing it
- **Backup**: The settings, and separately the learned words and pinned clipboard items, saved to files you choose and restored from them; settings can also be restored on the first run
- **Language**: English or Polish, independent of the system language

## Permissions

- **Vibration**: The light and strong key vibration
- No Internet permission

## Requirements

- Android 14 (API level 34) or higher

## Building

```bash
git clone https://git.hnet.sh/hkr/keyboard.git
cd keyboard
./gradlew :app:assembleDebug
```

Set the Android SDK path in `local.properties` (`sdk.dir=…`) first. Unit tests run with `./gradlew test`. The bundled dictionaries are built from AOSP’s word lists by `dictionaries/build.py` (see `dictionaries/README.md`).

## Contributing

Development happens on [git.hnet.sh](https://git.hnet.sh/hkr/keyboard). The [GitHub repository](https://github.com/legal-hkr/keyboard) is a read-only mirror, updated on every push, and the place to report problems:

- **Issues**: Open them on [GitHub](https://github.com/legal-hkr/keyboard/issues), with the app version and your Android version
- **Pull requests**: Welcome on GitHub as well, but they can’t be merged there – accepted changes are applied on git.hnet.sh and reach the mirror from there, so the pull request itself ends up closed rather than merged

## Tech stack

- **Language**: Kotlin
- **Min SDK**: Android 14 (API 34), **target SDK**: API 37
- **UI**: Jetpack Compose with Material 3 Expressive, also for the keyboard itself
- **Dictionaries**: AOSP LatinIME’s binary format (version 202), read in place by the app’s own reader; Polish and English (US) word lists from AOSP
- **Data**: DataStore for settings, the learned words as JSON in the phone’s credential-encrypted storage
- **Autofill**: [AndroidX Autofill](https://developer.android.com/jetpack/androidx/releases/autofill) for password manager suggestions

## License

[GPL-3.0](https://www.gnu.org/licenses/gpl-3.0.en.html)

The bundled dictionaries’ word lists come from the Android Open Source Project under the Apache License 2.0. Their word pairs:

- **Polish**: derived from the KWJP100 n-gram lists of Korpus Współczesnego Języka Polskiego, © Instytut Podstaw Informatyki PAN ([github.com/ipipan/kwjp100-varia](https://github.com/ipipan/kwjp100-varia)), licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/); filtered, combined and converted
- **English (US)**: derived from the Google Books Ngram Viewer Exports, version 3 (20200217), by Google ([storage.googleapis.com/books/ngrams/books/datasetsv3.html](https://storage.googleapis.com/books/ngrams/books/datasetsv3.html)), licensed under [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/); aggregated, filtered and converted

How they were made: `dictionaries/README.md`.

The emoji list comes from [Unicode Emoji](https://www.unicode.org/Public/emoji/latest/emoji-test.txt) and their names for search from the annotations of [Unicode CLDR](https://github.com/unicode-org/cldr), © Unicode, Inc., licensed under the [Unicode License v3](https://www.unicode.org/license.txt); selected and converted by `emoji/build.py`.

## Acknowledgments

- [Claude](https://claude.ai) by Anthropic – AI assistant that provided valuable support during the development process, helping with code implementation, architecture decisions, and documentation
