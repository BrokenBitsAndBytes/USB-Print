# USB Print

<p align="center">
  <img src="docs/hero.png" width="450" alt="USB Print Overview" />
</p>

**USB Print** is a native Android application designed for direct, offline USB-OTG printing to PCL monochrome laser printers without requiring Wi-Fi, a local network, or a computer.

Developed and validated end-to-end on a **Brother HL-5340D** laser printer, with broad compatibility across standard PCL 5e / PCL 6 office lasers (including HP LaserJet, Brother, and Lexmark).

---

## 🚀 Key Features

* **Direct USB-OTG Hardware Communication:**
  * Auto-discovers supported printers via standard USB Printer Class (`0x07`) and Vendor ID.
  * Direct byte streaming across USB Bulk-OUT endpoints with non-blocking coroutine I/O.
* **Multi-Format Document Ingestion:**
  * **PDF Documents:** Native rendering via Android `PdfRenderer`.
  * **Plain Text (`.txt`):** Auto-paginated with monospace layout and standard margins.
  * **Live Webpages & URLs:** Ingests live URLs or shared browser links, rendering them into printable documents via an off-screen `WebView` engine.
* **Smart Page Geometry & Scaling:**
  * **Auto-Orientation:** Automatically detects landscape documents and rotates them 90° to match the physical paper feed.
  * **Fit vs. Fill Scaling:** Eliminates the "tiny media with massive margins" bug by scaling content to fill printable boundaries while maintaining aspect ratio.
* **Hardware-Level Duplexing (Double-Sided):**
  * Motorized 2-sided printing via hardware PCL commands (`<ESC>&l1S` / `<ESC>&l2S`):
    * **1-Sided (Simplex)**
    * **2-Sided Long-Edge** (Book binding)
    * **2-Sided Short-Edge** (Notepad / calendar binding)
* **Granular Print Controls:**
  * **Copies Stepper:** Hardware PCL copy commands (`@PJL SET COPIES = N`).
  * **Pages to Print:** Print All Pages, Current Previewed Page, or custom ranges (e.g., `1-3, 5`).
  * **Paper Sizes Dropdown:** Letter (8.5 × 11 in), A4, and Legal.
* **System-Wide "Share to Print":**
  * Registered Android `ACTION_SEND` and `ACTION_VIEW` target from Chrome, Google Drive, Files, WhatsApp, etc.
* **Hardware Resilience & Safety:**
  * Live **Cancel Print** button that immediately halts transmission and flushes the laser engine with a PCL reset (`<ESC>E`).
  * Cable disconnect safety preventing app crashes if the OTG cable is pulled mid-job.
* **Modern Material 3 Interface:**
  * Full system **Dark Theme** support with a true-white paper preview sheet.
  * Connected segmented pill toggles and custom adaptive launcher icon.

---

## 🛠️ Supported Hardware

* **Primary Verified Model:** Brother HL-5340D (High-speed monochrome duplex laser).
* **Compatibility:** Compatible with laser printers supporting standard **PCL 5e / PCL 6** over USB (Brother HL/DCP/MFC series, HP LaserJet series, Lexmark, etc.).
* **Connection Requirement:** Standard USB-OTG adapter or USB-C to USB-B printer cable.

---

## 📲 How to Install & Use

1. **Download the APK:** Go to the **[Releases](../../releases)** section of this repository and download the latest **`USBPrint-v1.0.0.apk`** under **Assets**.
2. **Connect to Printer:** Plug your USB-OTG cable into your phone and laser printer. Tap **"Find Printer"** and grant USB Host permissions.
3. **Print:** Select a file or enter a web URL (or share to USB Print from another app), verify the live preview, and tap **"PRINT"**!

---

## 📱 Engineering Note

*This entire application—from initial Git scaffolding, Gradle configuration, low-level USB drivers, and Jetpack Compose UI—was engineered, tested, and maintained directly from an Android smartphone using GitHub Codespaces and GitHub Actions CI/CD.*
