# <img src="ASSETS/logo.png" alt="HAdo Logo" width="48" align="top"> HAdo

Privacy-first Android home screen widget for your Home Assistant to-do lists.

<a href="https://play.google.com/store/apps/details?id=com.baer.hado">
  <img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="80">
</a>

## Screenshots

| Widget | List Editor | Item Detail |
|--------|-------------|-------------|
| ![Widget](screenshots/04_widget_light.png) | ![Editor](screenshots/06_add_item_activity_light.png) | ![Detail](screenshots/07_item_detail_light.png) |

## Features

- **Home screen widget**: view and manage your to-do lists directly from your home screen
- **Multi-list support**: display multiple to-do lists in a single widget
- **Carousel mode**: show one list at a time and page through them with arrows or dots
- **Quick add**: add items from the widget or the full-screen editor
- **Drag to reorder**: reorder items with drag handles (requires local_todo or similar)
- **Due dates & times**: set due dates with overdue highlighting
- **Markdown descriptions**: add rich-text descriptions to your to-do items
- **Per-list icons**: customize each list with emoji, image, or HA entity icons
- **Customizable widget**: font size, opacity, compact mode, dark/light theme
- **Material You**: dynamic colors that follow your system theme
- **Local Mode**: use it as a standalone to-do widget without Home Assistant
- **Direct HA communication**: connects directly to your HA instance, no cloud required
- **OAuth2 authentication**: secure login via Home Assistant's OAuth flow
- **Zero tracking**: no analytics, no ads, no data collection

## Requirements

- Android 13 (API 33) or higher
- A running Home Assistant instance accessible from your device

## Installation

### From Releases

Download the latest APK from [Releases](https://github.com/IT-BAER/hado/releases).

### Build from Source

```bash
git clone https://github.com/IT-BAER/hado.git
cd hado
./gradlew assembleDebug
```

The APK will be in `app/build/outputs/apk/debug/`.

## Blueprints

### To-do list reminder on arrival

Notify when you arrive at a zone that has matching to-do lists with open items, and tap the notification to open the list in HAdo via the `hado://list/<entity_id>` deep link. Zones and lists can be matched by name or mapped explicitly (many zones to many lists). Needs HAdo 1.4.0+.

In your own Companion app notifications, write the link as `deep-link://hado://list/<entity_id>` (in `clickAction` or a `URI` action). Without the `deep-link://` prefix the Companion app opens the link as a Home Assistant page instead of HAdo. If you imported the blueprint before this fix, re-import it.

<a href="https://my.home-assistant.io/redirect/blueprint_import/?blueprint_url=https%3A%2F%2Fgithub.com%2FIT-BAER%2Fhado%2Fblob%2Fmain%2Fdocs%2Fexamples%2Fblueprints%2Fhado_location_list_reminder.yaml"><img src="https://my.home-assistant.io/badges/blueprint_import.svg" alt="Open your Home Assistant instance and show the blueprint import dialog with a specific blueprint pre-filled." width="300"></a>

## Tech Stack

| Component | Library |
|-----------|---------|
| UI | Jetpack Compose + Material 3 |
| Widget | Glance 1.1.0 |
| Networking | OkHttp + Retrofit |
| DI | Hilt |
| Background Sync | WorkManager |
| Markdown | Markwon |
| Security | EncryptedSharedPreferences |

## Privacy

HAdo does not collect, transmit, or share any data with third parties. All communication happens directly between your device and your Home Assistant instance over HTTPS.

See [PRIVACY.md](PRIVACY.md) for the full privacy policy.

## License

Apache License 2.0. See [LICENSE](LICENSE) for details.

## Contributing

Issues and feature requests are welcome. Please open an issue before submitting pull requests.

## 💜 Support

If you like HAdo, consider supporting this and future work, which heavily relies on coffee:

<div align="center">
<a href="https://www.buymeacoffee.com/itbaer" target="_blank"><img src="https://github.com/user-attachments/assets/64107f03-ba5b-473e-b8ad-f3696fe06002" alt="Buy Me A Coffee" style="height: 60px; max-width: 217px;"></a>
<br>
<a href="https://www.paypal.com/donate/?hosted_button_id=5XXRC7THMTRRS" target="_blank">Donate via PayPal</a>
</div>
