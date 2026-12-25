<p align="center">
  <img src="assets/logo.svg" alt="wavhop" width="180" />
</p>

<p align="center">
  End-to-end encrypted (<code>AES-256-GCM</code>) cross-device media bridge replicating <strong>Spotify Connect</strong> for any media playing on Windows PCs, surfaced as a native Android lock-screen &amp; quick-settings media notification.
</p>

<p align="center">
  <a href="https://wavhop.tech/">
    <img src="https://img.shields.io/badge/Website-wavhop.tech-FF523F?style=for-the-badge" alt="Website" />
  </a>
  <a href="https://github.com/mmaarij/wavhop/releases/latest">
    <img src="https://img.shields.io/github/v/release/mmaarij/wavhop?label=Latest%20Release&color=EAB308&style=for-the-badge" alt="Latest Release" />
  </a>
  <a href="https://wavhop.statuspage.me/">
    <img src="https://img.shields.io/badge/Relay%20Status-wavhop.statuspage.me-22C55E?style=for-the-badge" alt="Relay Status" />
  </a>
</p>

---

**wavhop** is a free, open-source, end-to-end encrypted (`AES-256-GCM`) cross-device media bridge that replicates **Spotify Connect** for *any* media playing on one or more Windows PCs (YouTube Music in a browser, Spotify, VLC, local video/audio players) and surfaces it as a **native Android system media notification** (lock screen, quick settings media card, seek scrubber, and physical hardware volume buttons) without needing to open the Android app during daily use.

> **Live Relay Status:** Check real-time uptime and latency for the hosted MQTT relay at **[https://wavhop.statuspage.me/](https://wavhop.statuspage.me/)**.

---

## Why wavhop Exists

- **Bypasses Wi-Fi Client Isolation:** Traditional tools (KDE Connect, Windows Phone Link) rely on local subnet discovery (`mDNS`/UDP), which fails on university/student accommodation Wi-Fi and public networks with AP/client isolation enabled, while Bluetooth AVRCP is limited in range and reliability.
- **Cross-Network Cloud Relay:** Both the Windows PC and Android phone connect outward over TLS (`mqtts://` on port `8883`) to a lightweight Eclipse Mosquitto 2.x broker hosted on an Oracle Cloud Always Free VM, enabling sub-second control even when the PC is on restrictive Wi-Fi and the phone is on mobile data.
- **Zero-Config & Privacy-First (E2EE):** Pairing is performed once by scanning a QR code generated on the Windows PC. All track metadata, album artwork, playback state, and remote commands are **End-to-End Encrypted (`AES-256-GCM`)** using a 256-bit key shared strictly via the QR code. The cloud broker only ever relays opaque Base64 ciphertext.
- **Multi-PC Arbitration:** One Android device can pair with multiple Windows PCs (e.g., *"Work Laptop"*, *"Gaming Rig"*) and automatically switch lock-screen media and volume control to whichever PC is actively playing.
- **Multi-Android Device Sync (Phone, Tablet & More):** One Windows PC can be paired with multiple Android devices at the same time (phone, tablet, secondary device). Mosquitto fans out encrypted state updates to all paired Android devices simultaneously, and any of them can control playback and master volume in real time.
- **Automatic Smartwatch & Fitness Band Support:** Because wavhop uses native Android `MediaSessionCompat` and `VolumeProviderCompat` controls, any paired smartwatch or fitness band (Wear OS, Galaxy Watch, Garmin, Xiaomi/Amazfit bands, etc.) automatically mirrors track info, playback buttons, and PC volume controls right on your wrist with zero extra setup.

---

## Download & Installation

Pre-built binaries for Windows and Android are published automatically on the **[GitHub Releases](https://github.com/mmaarij/wavhop/releases/latest)** page.

### 1. Install on Windows (Windows 10 / 11 x64)
1. Install from the **[Microsoft Store](https://apps.microsoft.com/detail/9NDJK790N1DQ)** *(recommended - Microsoft-signed with automatic updates)* or download **`Wavhop-Setup-win-x64.exe`** from the [latest release](https://github.com/mmaarij/wavhop/releases/latest).
2. If using the standalone installer, run `Wavhop-Setup-win-x64.exe` (no administrator/UAC prompt required - installs per-user to `%LOCALAPPDATA%\Programs\wavhop` with optional Windows sign-in auto-start).
3. wavhop runs quietly in your **System Tray**. Open it to customize your PC's friendly name, check paired Android devices, or click **`CHECK UPDATES`** whenever a newer release is available.
4. *(Uninstalling via Windows **Settings → Apps → Installed Apps** cleanly removes the executable, Start Menu shortcut, auto-start registry entry, and all stored DPAPI credentials.)*

### 2. Install on Android (Android 8.0+ Phone or Tablet)
1. Install from **[Google Play](https://play.google.com/store/apps/details?id=com.wavhop.app)** *(recommended - automatic updates)* or download **`Wavhop-android.apk`** from the [latest release](https://github.com/mmaarij/wavhop/releases/latest) onto your Android device and install it (enable *"Install unknown apps"* for your browser/files app if prompted).
2. Open **wavhop** and grant **Notifications** and **Unrestricted Battery** when prompted so the background bridge stays alive with the screen off and automatically reconnects after phone restarts.

### 3. Pair via QR Code (Zero-Config)
1. On your Windows PC, open wavhop from the System Tray and click **`PAIR ANDROID PHONE (QR)`**.
2. On your Android device, tap **`PAIR PC (SCAN QR)`** and scan the QR code on your monitor.
3. The QR window on Windows automatically flashes **`PAIRED!`** and closes. You never need to open the Android app again - play any audio or video on your PC and native controls (with album artwork, live seek bar, and hardware volume button support) will appear on your phone, tablet, and paired smartwatch!

---

## Repository Structure

```text
wavhop/
├── .github/
│   └── workflows/
│       ├── deploy-cloud.yml            # GitHub Actions CI/CD: runs pytest & auto-deploys cloud_app to OCI VM
│       ├── deploy-pages.yml            # GitHub Actions Pages: deploys website/ to wavhop.tech
│       └── release-apps.yml            # GitHub Actions Release: publishes Windows installer, MS Store MSIX & Android APK/Play AAB
├── LICENSE                             # GNU Affero General Public License v3.0 (AGPL-3.0)
├── README.md                           # Full project documentation & deployment guide
├── assets/                             # Brand SVG/ICO artwork and social banner assets
├── website/                            # Static landing page hosted on GitHub Pages (https://wavhop.tech)
│   ├── index.html                      # Interactive bridge preview, live release downloads & SEO/OG metadata
│   ├── privacy/index.html              # Privacy & Code Signing Policy page (https://wavhop.tech/privacy)
│   ├── 404.html                        # Custom GitHub Pages 404 page
│   ├── styles.css                      # Responsive deep-carbon & warm-yellow stylesheet
│   ├── app.js                          # Live demo controller, GitHub Releases fetcher & relay health check
│   ├── CNAME                           # Custom domain configuration (wavhop.tech)
│   ├── robots.txt / sitemap.xml        # Search engine crawl & indexing files
│   ├── favicon.ico / favicon-96x96.png / favicon.svg / apple-touch-icon.png
│   └── assets/                         # Logo SVGs & 1200x630 og-image.png
├── cloud_app/                          # Dockerized Mosquitto 2.x + Dynamic Security, FastAPI provisioner, Caddy TLS
│   ├── docker-compose.yml
│   ├── .env.example
│   ├── Caddyfile
│   ├── mosquitto/
│   │   ├── Dockerfile
│   │   ├── mosquitto.conf
│   │   └── entrypoint.sh
│   ├── api/
│   │   ├── Dockerfile
│   │   ├── requirements.txt
│   │   ├── app/
│   │   │   ├── main.py                 # FastAPI app (/health, POST /api/v1/devices/register with slowapi)
│   │   │   ├── config.py               # Environment-driven configuration
│   │   │   ├── schemas.py              # Strict Pydantic v2 models (forbids aes_key on cloud)
│   │   │   └── dynsec_client.py        # Mosquitto $CONTROL/dynamic-security/v1 admin client & ACL simulator
│   │   └── tests/
│   │       ├── conftest.py
│   │       ├── test_registration.py    # Provisioning, entropy, aes_key rejection & rate-limit tests
│   │       └── test_mosquitto_acls.py  # Cross-tenant & PC/Phone directional ACL isolation tests
│   └── deploy/
│       └── setup_oci.sh                # Oracle Cloud Ubuntu firewall (iptables), Docker & cert reload hook
├── windows_app/                        # C# (.NET 8) WPF System Tray app, SMTC, CoreAudio, DPAPI, QRCoder
│   ├── Wavhop.sln
│   ├── Wavhop.csproj
│   ├── Program.cs                      # Single-instance mutex & CLI startup flag entry point
│   ├── App.xaml / App.xaml.cs          # System Tray NotifyIcon & background service lifecycle
│   ├── AudioVolumeController.cs        # Windows CoreAudio master volume & mute controller
│   ├── GsmtcService.cs                 # SMTC multi-session monitor, 300x300 JPEG artwork cache & 7s heartbeat
│   ├── MqttBridgeService.cs            # MQTTnet TLS client with encrypted state & Last Will and Testament (LWT)
│   ├── Models/
│   │   └── ProtocolModels.cs           # Strict v1 JSON schemas (QR, State, Control, DPAPI profile)
│   ├── Services/
│   │   ├── AesGcmCryptoService.cs      # Base64([12-byte IV][UTF-8 ciphertext][16-byte GCM tag])
│   │   ├── ProvisioningClient.cs       # HTTPS client for POST /api/v1/devices/register
│   │   ├── SecureStorageService.cs     # Windows DPAPI (ProtectedData) encrypted credential storage
│   │   ├── StartupRegistryService.cs   # HKCU\...\Run auto-start manager
│   │   └── UpdateCheckerService.cs     # GitHub Releases auto-updater (installer & portable support)
│   ├── Views/
│   │   ├── TrayStatusWindow.xaml(.cs)  # Deep-carbon & warm-yellow status window with live artwork & relay status
│   │   └── QrPairingModal.xaml(.cs)    # QRCoder v1 E2EE pairing modal
│   ├── installer/
│   │   └── WavhopSetup.iss             # Inno Setup 6 per-user Windows installer & clean uninstaller script
│   └── Wavhop.Tests/
│       ├── Wavhop.Tests.csproj
│       ├── AesGcmCryptoServiceTests.cs # Cross-platform vector, IV randomness & tamper rejection tests
│       ├── ProtocolSerializationTests.cs
│       └── UpdateCheckerServiceTests.cs
└── android_app/                        # Kotlin, Jetpack Compose, CameraX + ML Kit, Multi-PC MediaSessionCompat
    ├── build.gradle.kts
    ├── settings.gradle.kts
    └── app/
        ├── build.gradle.kts
        └── src/
            ├── main/
            │   ├── AndroidManifest.xml
            │   ├── java/com/wavhop/app/
            │   │   ├── MainActivity.kt                 # Compose host & runtime permission coordinator
            │   │   ├── BootReceiver.kt                 # Auto-starts MediaBridgeService on boot if PCs are enabled
            │   │   ├── MediaBridgeService.kt           # Foreground Service, MQTTS manager, MediaSessionCompat & VolumeProviderCompat
            │   │   ├── crypto/
            │   │   │   └── AesGcmCrypto.kt             # javax.crypto AES/GCM/NoPadding matching C# binary layout
            │   │   ├── data/
            │   │   │   ├── ProtocolModels.kt           # v1 QR validator, DecryptedPcMediaState & ControlCommandPayloadV1
            │   │   │   ├── PairedPcRepository.kt       # EncryptedSharedPreferences store & reactive StateFlows
            │   │   │   └── AndroidUpdateChecker.kt     # GitHub Releases update checker for signed APK releases
            │   │   ├── service/
            │   │   │   ├── KeepAliveWorker.kt          # Periodic WorkManager background service watchdog
            │   │   │   └── MultiPcSessionArbitrator.kt # Multi-PC active session priority & stale timeout arbitrator
            │   │   └── ui/
            │   │       ├── theme/Theme.kt              # Unified deep-carbon (#0A0A0A) & warm-yellow (#EAB308/#FACC15) theme
            │   │       ├── MainViewModel.kt            # MVVM state holder & UI-only relay health checker
            │   │       ├── DashboardScreen.kt          # Paired PCs table, live badges, album art & controls
            │   │       └── QrScannerScreen.kt          # CameraX + Google ML Kit Barcode Scanner
            │   └── res/
            │       ├── drawable/                       # Adaptive launcher vector layers & notification icon
            │       └── mipmap-anydpi-v26/              # Adaptive launcher icon definitions
            └── test/java/com/wavhop/app/
                ├── AesGcmCryptoTest.kt                 # Cross-platform C# <-> Kotlin vector & v1 schema tests
                ├── AndroidUpdateCheckerTest.kt         # Release version comparison & APK selection tests
                └── MultiPcSessionArbitratorTest.kt     # Multi-PC switching, fallback & LWT/timeout tests
```

---

## Protocol, Topic & Cryptographic Specification

### 1. MQTT Topic Hierarchy & Least-Privilege ACLs
When a Windows PC calls `POST /api/v1/devices/register`, `cloud_app` provisions two separate Mosquitto Dynamic Security identities via `$CONTROL/dynamic-security/v1`:

| Client Role | MQTT Topic Pattern | Allowed Operations |
| :--- | :--- | :--- |
| **Windows PC** (`mqtt_pc_{device_id}`) | `media/users/{user_id}/devices/{device_id}/state` | `publishClientSend` |
| **Windows PC** (`mqtt_pc_{device_id}`) | `media/users/{user_id}/devices/{device_id}/control` | `subscribeLiteral`, `publishClientReceive` |
| **Android Phone** (`mqtt_{device_id}`) | `media/users/{user_id}/devices/+/state` | `subscribePattern`, `publishClientReceive` |
| **Android Phone** (`mqtt_{device_id}`) | `media/users/{user_id}/devices/+/control` | `publishClientSend` |

### 2. End-to-End Encryption (`AES-256-GCM`)
- Every MQTT payload (including the PC's retained Last Will and Testament) is a Base64-encoded binary buffer:
  ```text
  [12-byte random IV][UTF-8 JSON ciphertext][16-byte GCM authentication tag]
  ```
- The 256-bit `aes_key` is generated locally on the Windows PC via `RandomNumberGenerator` and embedded directly in the pairing QR code. `cloud_app` never generates, receives, or logs `aes_key`.

### 3. JSON Payload Schemas (`v1`)

#### QR Code Pairing Payload (Displayed on PC → Scanned by Phone)
```json
{
  "v": 1,
  "broker": "mqtts://broker.example.com:8883",
  "user_id": "usr_9f8a7b6c5d4e",
  "device_id": "dev_1a2b3c4d5e6f",
  "device_name": "Maarij's Laptop",
  "username": "mqtt_dev_1a2b3c4d5e6f",
  "password": "high_entropy_random_password",
  "aes_key": "base64_encoded_32_byte_key"
}
```

#### Encrypted State Payload (`state` topic, PC → Phone)
```json
{
  "v": 1,
  "timestamp_ms": 1731600000000,
  "device_name": "Maarij's Laptop",
  "source_app": "YouTube Music",
  "status": "playing",
  "title": "Your Cat",
  "artist": "Slaughter Beach, Dog",
  "album": "Motorcycle.jpg",
  "position_ms": 153000,
  "duration_ms": 199000,
  "volume_percent": 65,
  "is_muted": false,
  "can_seek": true,
  "can_next": true,
  "can_previous": true,
  "artwork_base64": "optional_base64_300x300_jpeg"
}
```

#### Encrypted Control Payload (`control` topic, Phone → PC)
```json
{
  "v": 1,
  "timestamp_ms": 1731600001000,
  "action": "seek",
  "seek_position_ms": 90000,
  "volume_percent": 50
}
```
Supported `action` values: `"play"`, `"pause"`, `"toggle"`, `"next"`, `"previous"`, `"seek"`, `"set_volume"`, `"mute_toggle"`.

---

## Building & Running Tests Locally

### 1. Cloud Provisioning API (`cloud_app/`)
```bash
cd cloud_app/api
python -m venv .venv
# Windows:
.venv\Scripts\pip install -r requirements.txt
.venv\Scripts\pytest tests -v
# Linux / macOS:
.venv/bin/pip install -r requirements.txt
.venv/bin/pytest tests -v
```

### 2. Windows System Tray Application (`windows_app/`)
Requires the **.NET 8.0 SDK** on Windows 10/11 (`net8.0-windows10.0.19041.0`):
```powershell
# Run xUnit crypto & protocol serialization tests
dotnet test windows_app/Wavhop.sln

# Publish self-contained single-file win-x64 release executable
dotnet publish windows_app/Wavhop.csproj -c Release -r win-x64 --self-contained true -o windows_app/publish
```
The compiled single-file binary is output to `windows_app/publish/Wavhop.exe`.

### 3. Android Application (`android_app/`)
Requires **JDK 17** and Android SDK 34:
```powershell
cd android_app
.\gradlew.bat testDebugUnitTest assembleDebug
```
The installable debug APK is output to `android_app/app/build/outputs/apk/debug/app-debug.apk`.

---

## Oracle Cloud Always Free Setup & CI/CD Auto-Deployment

### 1. Provision the Always Free Instance
1. In the [Oracle Cloud Console](https://cloud.oracle.com/), create a **Canonical Ubuntu 22.04/24.04** instance using either Always Free shape with a public IPv4 address:
   - **`VM.Standard.E2.1.Micro`** (x86_64, 1 OCPU / 1 GB RAM - `setup_oci.sh` automatically adds a 2 GB swapfile for Docker builds), or
   - **`VM.Standard.A1.Flex`** (ARM64 / aarch64).
2. In your VCN **Default Security List**, add **Ingress Rules** for source `0.0.0.0/0` allowing:
   - **TCP `80,443`** (Caddy HTTPS & Let's Encrypt ACME challenge)
   - **TCP `8883`** (Mosquitto MQTTS TLS relay)
3. Point an **`A` record** for your domain (or free [DuckDNS](https://www.duckdns.org/) subdomain) to the VM's public IPv4 address.

### 2. First-Time Bootstrap on the Oracle VM
SSH into the VM and clone this repository into `~/wavhop`:
```bash
git clone https://github.com/<your-username>/wavhop.git ~/wavhop
cd ~/wavhop/cloud_app
chmod +x deploy/setup_oci.sh mosquitto/entrypoint.sh
sudo ./deploy/setup_oci.sh

cp .env.example .env
nano .env   # Set WAVHOP_DOMAIN, PUBLIC_BROKER_URL, and a 32-char MOSQUITTO_ADMIN_PASSWORD

sudo docker compose up -d --build
sleep 15
sudo docker compose restart mosquitto
curl https://<your-domain>/health
```

### 3. Automatic GitHub Actions Deployment & App Releases
- **Cloud Auto-Deploy ([deploy-cloud.yml](.github/workflows/deploy-cloud.yml)):** Every push to `main` touching `cloud_app/**` automatically runs `pytest` and deploys updates to your Oracle VM over SSH without touching your `.env` secrets or persistent Docker volumes (`mosquitto_data`, `caddy_data`). Add these three repository secrets in **GitHub → Settings → Secrets and variables → Actions**:
  - `OCI_HOST`: `<your-oci-public-ip>`
  - `OCI_USER`: `ubuntu`
  - `OCI_SSH_PRIVATE_KEY`: Contents of your SSH private key file
- **Windows & Android Auto-Releases ([release-apps.yml](.github/workflows/release-apps.yml)):** Every push to `main` touching `windows_app/**`, `android_app/**`, or `assets/**` automatically increments the version (`v1.0.<run_number>`), runs xUnit and JUnit tests, builds `Wavhop-Setup-win-x64.exe` and signed `Wavhop-android.apk` for GitHub Releases, and automatically publishes updates to the Microsoft Store (MSIX) and Google Play (AAB). Both apps include built-in update checkers ([UpdateCheckerService.cs](windows_app/Services/UpdateCheckerService.cs) and [AndroidUpdateChecker.kt](android_app/app/src/main/java/com/wavhop/app/data/AndroidUpdateChecker.kt)).
- **Website Auto-Deploy ([deploy-pages.yml](.github/workflows/deploy-pages.yml)):** Every push to `main` touching `website/**` deploys the static landing page automatically to GitHub Pages.

---

## Code Signing Policy

Free code signing for official Windows binaries is provided by **[SignPath.io](https://signpath.io/)**, certificate by **[SignPath Foundation](https://signpath.org/)**.

> **Status:** Our SignPath Foundation application is currently under review; Windows releases published prior to approval are unsigned.

- **Committers, Reviewers & Approvers:** `@mmaarij` (project maintainer, MFA-protected)
- **Build Pipeline:** All official binaries are built directly from public source via GitHub Actions ([release-apps.yml](.github/workflows/release-apps.yml)).
- **Privacy Policy:** [https://wavhop.tech/privacy](https://wavhop.tech/privacy)

---

## License

wavhop is free and open-source software licensed under the **[GNU Affero General Public License v3.0 (AGPL-3.0)](LICENSE)**.

You are free to use, study, modify, redistribute, and self-host wavhop. If you distribute modified versions or run a modified version as a network service, you must make the complete corresponding source code available under the same AGPL-3.0 license.
