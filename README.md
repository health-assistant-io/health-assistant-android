<!-- NEURONECTION:HEADER:START -->
<div align="center">

<img src="android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" alt="Health Assistant for Android logo" width="96">

# Health Assistant for Android

Pair your Android device with your self-hosted Health Assistant server.

[![Release](https://img.shields.io/github/v/release/health-assistant-io/health-assistant-android)](https://github.com/health-assistant-io/health-assistant-android/releases) [![License](https://img.shields.io/badge/license-Apache--2.0-green.svg)](LICENSE) [![Status: beta](https://img.shields.io/badge/status-beta-yellow.svg)](#scope--limitations) [![Platforms: Android](https://img.shields.io/badge/platform-Android-lightgrey.svg)](#quick-start)

**[Get the APK](#android) · [Documentation](#documentation)**

Part of the <a href="https://neuronection.com/"><picture><source media="(prefers-color-scheme: dark)" srcset="https://neuronection.com/logos/neuronection-dark.png?v=4"><img src="https://neuronection.com/logos/neuronection.png?v=4" height="22" align="middle" alt=""></picture>&nbsp;<picture><source media="(prefers-color-scheme: dark)" srcset="https://neuronection.com/logos/neuronection-wordmark-dark.png?v=4"><img src="https://neuronection.com/logos/neuronection-wordmark.png?v=4" height="14" align="middle" alt="Neuronection"></picture></a> family

</div>
<!-- NEURONECTION:HEADER:END -->

## What is Health Assistant for Android?

**Requires a [self-hosted Health Assistant server](https://github.com/health-assistant-io/health-assistant/blob/main/docs/INSTALL.md).** Review records on your phone, sync selected Health Connect measurements and revisit saved information offline.

<!-- NEURONECTION:INSTALLATION:START -->
## Quick start

### Android

| Platform | Stable download |
| --- | --- |
| Android 9+ | <a href="https://github.com/health-assistant-io/health-assistant-android/releases/latest/download/health-assistant-android-latest.apk" title="Download Android 9+ APK"><img src="https://api.iconify.design/lucide/download.svg?color=%230969da" width="16" height="16" align="middle" alt=""> Download APK</a> |

[All releases](https://github.com/health-assistant-io/health-assistant-android/releases)
<!-- NEURONECTION:INSTALLATION:END -->

### First steps

1. Download the APK above. Allow your browser or file manager to install it, then turn that permission off again.
2. On the server, open the bridge integration for the intended patient and display the **connect QR**.
3. Scan the code in the app or enter the pairing details manually. Choose **Simple** or **Advanced** mode.
4. Grant only the Health Connect permissions you want, then check the sync status on **Home**.

## Features

| Task | What you can do |
| --- | --- |
| [Check your day](docs/user/features.md) | Review recent readings, medications, alerts and sync status. |
| [Sync measurements](docs/user/getting-started.md) | Choose which Health Connect data types to share with your server. |
| [Review records](docs/user/features.md) | Check biomarker charts, examinations and saved documents. |
| [Protect access](docs/user/offline-and-data.md#app-lock) | Set an app lock before sharing your device. |
| [Work offline](docs/user/offline-and-data.md) | Reopen cached records and queue edits until connectivity returns. |

<!-- NEURONECTION:LANGUAGES:START -->
## Languages

English · Ελληνικά · español · Deutsch · français · 简体中文
<!-- NEURONECTION:LANGUAGES:END -->

<!-- NEURONECTION:DOCUMENTATION:START -->
## Documentation

| Task | Guides |
| --- | --- |
| Connect | [Pair your server](docs/user/getting-started.md) · [Features](docs/user/features.md) |
| Manage data | [Offline access](docs/user/offline-and-data.md) · [Troubleshooting](docs/user/troubleshooting.md) |
| Build and contribute | [Android builds](docs/dev/development.md) · [Architecture](docs/dev/architecture.md) · [All guides](docs/README.md) |
<!-- NEURONECTION:DOCUMENTATION:END -->

## Privacy & data

Each pairing connects to one patient without storing your server login. Selected readings sync directly to your server over HTTPS. Previously opened records stay in an encrypted cache for that connection. Check sync status before disconnecting if edits are pending. Enable [app lock](docs/user/offline-and-data.md#app-lock) with biometrics or a PIN.

<!-- NEURONECTION:SECURITY:START -->
## Security

Report vulnerabilities privately using the [security policy](SECURITY.md).
<!-- NEURONECTION:SECURITY:END -->

## Scope & limitations

Android 9 or later is required. Cached readings can be out of date. Check the last update time and use the web app for advanced editing. Push notifications require a UnifiedPush distributor. Otherwise the app polls on its sync schedule. Some Greek strings still fall back to English.

<!-- NEURONECTION:COMMUNITY:START -->
## Community & support

[![Join our Discord](https://img.shields.io/badge/Join_our_Discord-5865F2?logo=discord&logoColor=white)](https://discord.gg/Wfx5J9RZRh)
[![Follow Neuronection on LinkedIn][linkedin-follow-badge]](https://www.linkedin.com/company/144838950/)

- [Troubleshoot common problems](docs/user/troubleshooting.md).
- [Report a bug or suggest a feature](https://github.com/health-assistant-io/health-assistant-android/issues). Leave personal data and credentials out of public posts.
- [Contribute to the project](CONTRIBUTING.md) and read the [code of conduct](CODE_OF_CONDUCT.md).

[linkedin-follow-badge]: https://img.shields.io/badge/Follow_on_LinkedIn-0A66C2?logo=data%3Aimage%2Fsvg%2Bxml%3Bbase64%2CPHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHZpZXdCb3g9IjAgMCAyNCAyNCIgZmlsbD0id2hpdGUiPjxwYXRoIGQ9Ik0yMC40NSAyMC40NWgtMy41NXYtNS41N2MwLTEuMzMtLjAzLTMuMDQtMS44NS0zLjA0LTEuODUgMC0yLjE0IDEuNDUtMi4xNCAyLjk0djUuNjdIOS4zNlY5aDMuNDF2MS41NmguMDVjLjQ4LS45IDEuNjQtMS44NSAzLjM3LTEuODUgMy42IDAgNC4yNyAyLjM3IDQuMjcgNS40NnY2LjI4ek01LjM0IDcuNDNhMi4wNiAyLjA2IDAgMSAxIDAtNC4xMiAyLjA2IDIuMDYgMCAwIDEgMCA0LjEyek03LjEyIDIwLjQ1SDMuNTZWOWgzLjU2djExLjQ1ek0yMi4yMiAwSDEuNzdDLjc5IDAgMCAuNzcgMCAxLjcydjIwLjU1QzAgMjMuMjMuNzkgMjQgMS43NyAyNGgyMC40NWMuOTggMCAxLjc4LS43NyAxLjc4LTEuNzNWMS43MkMyNCAuNzcgMjMuMiAwIDIyLjIyIDB6Ii8%2BPC9zdmc%2B
<!-- NEURONECTION:COMMUNITY:END -->

<!-- NEURONECTION:ECOSYSTEM:START -->
---

<div align="center">

<a href="https://neuronection.com/" title="Neuronection family"><picture><source media="(prefers-color-scheme: dark)" srcset="https://neuronection.com/logos/neuronection-dark.png?v=4"><img src="https://neuronection.com/logos/neuronection.png?v=4" height="32" align="middle" alt=""></picture>&nbsp;<picture><source media="(prefers-color-scheme: dark)" srcset="https://neuronection.com/logos/neuronection-wordmark-dark.png?v=4"><img src="https://neuronection.com/logos/neuronection-wordmark.png?v=4" height="21" align="middle" alt="Neuronection"></picture></a>

<table>
  <tr>
    <td width="50%" align="center" valign="top">
      <img src="https://neuronection.com/logos/health.png?v=4" height="28" alt="Health Assistant">
      <br>
      <a href="https://neuronection.com/en/health/"><strong>Health Assistant</strong></a>
      <br><sub>Keep health records on your own server and track changes in lab results over time.</sub>
    </td>
    <td width="50%" align="center" valign="top">
      <img src="https://neuronection.com/logos/career.png?v=4" height="28" alt="Career Assistant">
      <br>
      <a href="https://neuronection.com/en/career/"><strong>Career Assistant</strong></a>
      <br><sub>Compare career paths, find openings and tailor your CV to a role.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center" valign="bottom">
      <a href="https://github.com/health-assistant-io/health-assistant" title="Health Assistant on GitHub"><img src="https://api.iconify.design/mdi/github.svg?color=%230969da" width="18" height="18" align="middle" alt="Health Assistant on GitHub"></a>
      &nbsp;&nbsp;
      <a href="https://health-assistant.io/docs" title="Health Assistant Docs"><img src="https://api.iconify.design/lucide/book-open.svg?color=%230969da" width="17" height="17" align="middle" alt=""> Docs</a>
      &nbsp;&nbsp;
      <a href="https://health-assistant.io" title="Health Assistant Website"><img src="https://api.iconify.design/lucide/globe.svg?color=%230969da" width="17" height="17" align="middle" alt=""> Website</a>
    </td>
    <td width="50%" align="center" valign="bottom">
      <a href="https://github.com/neuronection/career-assistant" title="Career Assistant on GitHub"><img src="https://api.iconify.design/mdi/github.svg?color=%230969da" width="18" height="18" align="middle" alt="Career Assistant on GitHub"></a>
      &nbsp;&nbsp;
      <a href="https://github.com/neuronection/career-assistant/tree/main/docs" title="Career Assistant Docs"><img src="https://api.iconify.design/lucide/book-open.svg?color=%230969da" width="17" height="17" align="middle" alt=""> Docs</a>
      &nbsp;&nbsp;
      <a href="https://neuronection.com/en/career/" title="Career Assistant Website"><img src="https://api.iconify.design/lucide/globe.svg?color=%230969da" width="17" height="17" align="middle" alt=""> Website</a>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center" valign="top">
      <img src="https://neuronection.com/logos/study.png?v=4" height="28" alt="Study Assistant">
      <br>
      <a href="https://neuronection.com/en/study/"><strong>Study Assistant</strong></a>
      <br><sub>Turn course materials into study notes and practice questions.</sub>
    </td>
    <td width="50%" align="center" valign="top">
      <img src="https://neuronection.com/logos/desktop.png?v=4" height="28" alt="Desktop Assistant">
      <br>
      <a href="https://neuronection.com/en/desktop/"><strong>Desktop Assistant</strong></a>
      <br><sub>Use a global shortcut to ask questions by text or voice on Windows, Linux and macOS.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center" valign="bottom">
      <a href="https://github.com/neuronection/study-assistant" title="Study Assistant on GitHub"><img src="https://api.iconify.design/mdi/github.svg?color=%230969da" width="18" height="18" align="middle" alt="Study Assistant on GitHub"></a>
      &nbsp;&nbsp;
      <a href="https://github.com/neuronection/study-assistant/tree/main/docs" title="Study Assistant Docs"><img src="https://api.iconify.design/lucide/book-open.svg?color=%230969da" width="17" height="17" align="middle" alt=""> Docs</a>
      &nbsp;&nbsp;
      <a href="https://neuronection.com/en/study/" title="Study Assistant Website"><img src="https://api.iconify.design/lucide/globe.svg?color=%230969da" width="17" height="17" align="middle" alt=""> Website</a>
    </td>
    <td width="50%" align="center" valign="bottom">
      <a href="https://github.com/neuronection/desktop-assistant" title="Desktop Assistant on GitHub"><img src="https://api.iconify.design/mdi/github.svg?color=%230969da" width="18" height="18" align="middle" alt="Desktop Assistant on GitHub"></a>
      &nbsp;&nbsp;
      <a href="https://github.com/neuronection/desktop-assistant/tree/main/docs" title="Desktop Assistant Docs"><img src="https://api.iconify.design/lucide/book-open.svg?color=%230969da" width="17" height="17" align="middle" alt=""> Docs</a>
      &nbsp;&nbsp;
      <a href="https://neuronection.com/en/desktop/" title="Desktop Assistant Website"><img src="https://api.iconify.design/lucide/globe.svg?color=%230969da" width="17" height="17" align="middle" alt=""> Website</a>
    </td>
  </tr>
</table>

<img src="https://api.iconify.design/lucide/mail.svg?color=%230969da" width="17" height="17" align="middle" alt=""> [info@health-assistant.io](mailto:info@health-assistant.io) · [info@neuronection.com](mailto:info@neuronection.com)

---

**Created and maintained by**<br>
<a href="https://github.com/constLiakos" title="Ilias Chatzopoulos on GitHub"><img src="https://api.iconify.design/mdi/github.svg?color=%230969da" width="18" height="18" align="middle" alt=""> Ilias Chatzopoulos</a>

<a href="https://buymeacoffee.com/neuronection" title="Support Neuronection on Buy Me a Coffee"><img src="https://cdn.buymeacoffee.com/buttons/v2/default-yellow.png" height="36" alt="Buy me a coffee"></a>

</div>
<!-- NEURONECTION:ECOSYSTEM:END -->

<!-- NEURONECTION:LICENSE:START -->
## License

[Apache License 2.0](LICENSE)
<!-- NEURONECTION:LICENSE:END -->
