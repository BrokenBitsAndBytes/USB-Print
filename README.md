# BrotherPrint 🖨️📱

**BrotherPrint** is a native Android application designed for direct, offline USB-OTG printing to Brother monochrome laser printers without requiring Wi-Fi, a local network, or a computer.

Developed and verified end-to-end on a **Brother HL-5340D** laser printer.

---

## 🚀 Features

* **Direct USB-OTG Hardware Communication:**
  * Auto-detects Brother printers via Vendor ID (`0x04F9`) and USB Printer Class (`0x07`).
  * Direct byte streaming across USB Bulk-OUT endpoints with chunked coroutine buffering.
* **Multi-Format Document Ingestion:**
  * **PDF Documents:** Native rendering via Android `PdfRenderer`.
  * **Plain Text (`.txt`):** Auto-paginated with 12pt monospace layout and margins.
  * **Webpages & URLs:** Ingests live URLs or shared browser links, rendering them into printable documents via off-screen `WebView`.
* **Smart Page Geometry & Scaling:**
  * **Auto-Orientation:** Automatically rotates landscape documents 90° to match the physical paper feed.
  * **Fit vs. Fill Scaling:** Eliminates the "tiny media with massive margins" bug by scaling content to fill printable boundaries while maintaining aspect ratio.
* **Hardware-Level Duplexing (Double-Sided):**
  * Hardware PCL commands (`<ESC>&l1S` / `<ESC>&l2S`) for motorized 2-sided printing:
    * **1-Sided (Simplex)**
    * **2-Sided Long-Edge** (Standard book binding)
    * **2-Sided Short-Edge** (Notepad / calendar binding)
* **Granular Print Controls:**
  * **Copies Stepper:** Hardware PCL copy commands (`@PJL SET COPIES = N`).
  * **Page Range Selection:** Print All Pages, Current Page, or custom ranges (e.g., `1-3, 5`).
  * **Paper Sizes:** Letter (8.5 × 11 in), A4, and Legal.
* **System-Wide "Share to Print":**
  * Registered Android `ACTION_SEND` and `ACTION_VIEW` target from Chrome, Google Drive, Files, WhatsApp, etc.
* **Hardware Resilience & Safety:**
  * Emergency **Cancel Print** button that flushes the laser engine with a PCL reset (`<ESC>E`).
  * Cable disconnect safety preventing app crashes if the OTG cable is pulled mid-job.
* **Seamless Continuous Delivery:**
  * Cloud-compiled via **GitHub Actions**.
  * Persistent development keystore ensuring all APK updates install seamlessly over existing installations.

---

## 🛠️ Supported Hardware

* **Verified Hardware:** Brother HL-5340D monochrome duplex laser printer.
* **Compatibility:** Compatible with Brother laser printers supporting **PCL 5e / PCL 6** over USB (HL-2000, HL-5000, HL-6000 series, and many DCP/MFC models).
* **Connection:** Standard USB-OTG adapter or USB-C to USB-B cable.

---

## 🏗️ Technical Architecture

* `com.github.brotherprint.usb` — USB Host manager, device discovery, runtime permissions, and chunked Bulk-OUT streaming.
* `com.github.brotherprint.pcl` — PJL header formatting, hardware duplex/copy commands, and PCL raster graphics generation.
* `com.github.brotherprint.renderer` — `PdfRenderer`, text pagination, web-to-PDF conversion, and Floyd-Steinberg dithering.
* `com.github.brotherprint.model` — Geometry models, paper sizes, orientation policies, and duplex modes.

---

## 📲 How to Install & Use

1. **Download:** Go to the **Actions** tab of this repository, tap the latest successful run, and download the `BrotherPrint-Debug-APK` artifact.
2. **Connect:** Plug your USB-OTG cable into your phone and Brother laser printer. Tap **"Find Printer"** and grant USB Host permissions.
3. **Print:** Select a file or enter a web URL (or share to BrotherPrint from another app), verify the live preview, and tap **"Print Document"**!

---

## 📱 Engineering Note

*This entire application was engineered, tested, and maintained directly from an Android smartphone using GitHub Codespaces and GitHub Actions CI/CD.*
