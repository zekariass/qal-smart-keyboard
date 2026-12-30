# UI strings: translation drafts, 2026-12-30

Drafts written by an AI model. **No native speaker has reviewed them.**

Only strings added or changed in this round are listed. Each row's note starts with the reason:

- **Stale**: the English text changed after the translation was written, or the string shares a term with one that did.
- **Untranslated copy**: the translation was identical to the English.
- **Wrong meaning**: the earlier draft did not say what the English says.

To correct a draft, edit the string in `android/<module>/src/main/res/values-<language>/`. In XML an apostrophe is written `\'`.

## Amharic (am)

| String name | English | Draft | Notes |
|---|---|---|---|
| `onb_tip_globe_long` (app) | Long-press 🌐 to switch languages and typing modes. | ቋንቋዎችንና የአጻጻፍ ዘዴዎችን ለመቀየር 🌐 ን ተጭነው ይያዙ። | Stale: English was rewritten; the old text described the old globe key behaviour. |
| `pm_lock` (app) | Lock | ቆልፍ | Wrong meaning: was "መንታ" ("twin"). |
| `pm_cancel` (app) | Cancel | ይቅር | Wrong meaning: was "ሰርዝ", the same word as Delete; "ይቅር" matches pd_cancel. |

## Tigrinya (ti)

| String name | English | Draft | Notes |
|---|---|---|---|
| `pm_lock` (app) | Lock | ቆልፍ | Wrong meaning: was "መንታ" ("twin"). |
| `pm_delete` (app) | Delete | ደምስስ | Wrong meaning: was "ሰርዝ" ("cancel"), the same word as Cancel; "ደምስስ" matches the other vault delete strings. |
| `onb_tip_globe_long` (app) | Long-press 🌐 to switch languages and typing modes. | ቋንቋታትን ኣገባብ ኣጻጽሓፍን ንምቕያር 🌐 ጸቒጥኩም ሓዙ። | Stale: English was rewritten; the old text described the old globe key behaviour. |
| `pm_title` (app) | Zekey Password Manager | ናይ Zekey መሕለፊ ቃል ኣመሓዳሪ | Untranslated copy: Unsure: was English. Amharic translates it. If this is a product name, keep the English. |
| `pm_edit_credential` (app) | Edit login | መእተዊ ኣስተኻኽል | Stale: "credential" became "login"; the old text was also Amharic, not Tigrinya. |
| `pm_delete_credential_title` (app) | Delete this login? | እዚ መእተዊ ይደምሰስ? | Stale: "credential" became "login". |
| `pm_delete_vault_dialog_body` (app) | This permanently deletes your encrypted vault and all saved logins on every device. This action cannot be undone. | እዚ ምስጢራዊ ካዝናኻን ኩሎም ዝተዓቀቡ መእተዊታትን ካብ ኩሎም መሳርሒታት ንሓዋሩ ይድምስስ። እዚ ተግባር ክምለስ ኣይከኣልን። | Stale: Same term as the other login strings. |
| `pm_autofill_unlock_subtitle` (app) | Verify it's you to fill your logins. | መእተዊታትካ ንምምላእ ንስኻ ምዃንካ ኣረጋግጽ። | Stale: Same term as the other login strings. |
| `pvx_short_audio` (app) | Audio is never kept by default | ድምጺ ብነባሪ ፈጺሙ ኣይዕቀብን | Wrong meaning: The verb was garbled. |
| `custom_section_key_style` (app) | Key style | ዓይነት መጠወቂ | Wrong meaning: Used a different, unclear word for "key". |
| `custom_preset_key` (app) | Key color %1$d | ሕብሪ መጠወቂ %1$d | Wrong meaning: Used a different, unclear word for "key". |
| `custom_photo_hint` (app) | Your photo is cropped and dimmed first, so the keys stay readable. | መጠወቂታት ንንባብ ቀሊል ምእንቲ ክኾኑ፣ ፎቶኹም መጀመርታ ይቕረጽን ይደብዝዝን። | Wrong meaning: Wrong word for "key"; "first" read as "priority". |
| `ai_limit_body_reset` (ime) | Your AI actions renew %1$s. Typing, suggestions and the rest of the keyboard keep working. | ናይ AI ተግባራትኩም %1$s ይሕደሱ። ምጽሓፍ፣ እማመታትን እቲ ካልእ ኪቦርድን ከም ልሙድ ይሰርሑ። | Wrong meaning: "keyboard" was rendered as a phrase that does not mean keyboard. |
| `ai_state_typing_works` (ime) | Typing, suggestions and the rest of the keyboard keep working. | ምጽሓፍ፣ እማመታትን እቲ ካልእ ኪቦርድን ከም ልሙድ ይሰርሑ። | Wrong meaning: "keyboard" was rendered as a phrase that does not mean keyboard. |
| `settings_pane_empty_title` (app) | Choose a setting | ቅጥዕ ምረጽ | Wrong meaning: Used the Amharic word for "setting". |
| `settings_pane_empty_body` (app) | Pick a row on the left to see and change it here. | ኣብዚ ንምርኣይን ንምቕያርን ካብ ጸጋም ሓደ መስርዕ ምረጽ። | Wrong meaning: "row" was rendered as "road". |
| `clip_pinned_meta` (ime) | Pinned · tap to paste | ተሰኪሉ · ንምልጣፍ ጠውቑ | Wrong meaning: "tap" was rendered as "taste". |
| `clip_empty_note` (ime) | Copied text is kept for 1 hour, up to %1$d items. Passwords are never kept. Long-press a clip to pin it. | ዝተቐድሐ ጽሑፍ ን1 ሰዓት ይጸንሕ፣ ክሳብ %1$d ኣቕሑ። ይለፍ ቃላት ፈጺሙ ኣይዕቀቡን። ንምስካል ነቲ ቅንጥብ ጸቒጥኩም ሓዙ። | Wrong meaning: The last sentence did not say "long-press". |
| `themes_custom_entry_title` (app) | Make your own | ናትኩም ስርሑ | Wrong meaning: Spelling mistake. |
| `acct_menu_backup_summary` (app) | Your vault, encrypted and synced | ካዝናኻ፣ ዝተመስጠረን ዝተመሳሰለን | Wrong meaning: "synced" was rendered as "agreed". |
| `home_ai_left_today` (app) | Actions left today | ሎሚ ዝተረፉ ተግባራት | Wrong meaning: "actions" was rendered as "initiatives". |
| `sk_languages_add` (app) | add, enable, turn on, more languages, new language, remove | ወስኽ፣ ኣብርህ፣ ዝያዳ ቋንቋታት፣ ሓድሽ ቋንቋ፣ ኣልግስ | Wrong meaning: Search keywords: "enable" was rendered as a word close to "trip up". |

## Afaan Oromoo (om)

| String name | English | Draft | Notes |
|---|---|---|---|
| `onb_tip_globe_long` (app) | Long-press 🌐 to switch languages and typing modes. | Afaanotaa fi haala barreessuu jijjiiruuf 🌐 tuqaatii qabadhaa. | Stale: English was rewritten; the old text described the old globe key behaviour. |
| `pm_title` (app) | Zekey Password Manager | Too'annoo Jechoota Icitii Zekey | Untranslated copy: Unsure: was English. Amharic translates it. If this is a product name, keep the English. |
| `pm_login_credential` (app) | Login | Seensa | Untranslated copy: Unsure: was "Login". "Seensa" matches home_logins, but other vault strings still say "Login". |
| `cal_era_ec` (ime) | E.C. | A.L.I. | Untranslated copy: Unsure: was "E.C.". Meant as Akka Lakkoofsa Itoophiyaa. |
| `cal_era_gc` (ime) | G.C. | A.L.A. | Untranslated copy: Unsure: was "G.C.". Meant as Akka Lakkoofsa Awurooppaa. |
| `pm_edit_credential` (app) | Edit login | Seensa fooyyessi | Stale: "credential" became "login". |
| `pm_delete_credential_title` (app) | Delete this login? | Seensa kana haquu? | Stale: "credential" became "login". |
| `pm_delete_vault_dialog_body` (app) | This permanently deletes your encrypted vault and all saved logins on every device. This action cannot be undone. | Kun vault icitii kee fi seensota kuufaman hunda meeshaalee hunda irraa dhaabbataan haqa. Kun deebi’ee hin fidamu. | Stale: "credentials" became "logins"; grammar also reworked. |
| `pm_autofill_unlock_subtitle` (app) | Verify it's you to fill your logins. | Seensota kee guutuuf eenyummaa kee mirkaneessi. | Stale: "credentials" became "logins". |
| `acct_menu_backup_summary` (app) | Your vault, encrypted and synced | Kuusaan kee, icciitiin cufamee walsimsiifame | Wrong meaning: "synced" was missing. |
| `pd_add_error` (app) | This word cannot be added. Use one word, without spaces. | Jecha kana dabaluun hin danda'amu. Jecha tokko qofa, iddoo duwwaa malee fayyadami. | Wrong meaning: Second sentence was garbled. |

## Still worth a native pass

The older strings were not read for meaning. Some older Tigrinya vault strings look like Amharic rather than Tigrinya.
