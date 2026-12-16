<div align="center">
  <img src="app/src/main/res/drawable/pulselens_icon.png" alt="PulseLens App Icon" width="96" height="96" />
  <h1>PulseLens</h1>
  <p><strong>On-Device Optical rPPG &amp; Contact PPG Biometric Monitor for Android</strong></p>

  <p>
    <a href="https://github.com/himadri2001/Pulse/actions/workflows/build-apk.yml">
      <img src="https://github.com/himadri2001/Pulse/actions/workflows/build-apk.yml/badge.svg" alt="Build Debug APK" />
    </a>
    <img src="https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026--36)-3DDC84?logo=android&logoColor=white" alt="Android 8.0+" />
    <img src="https://img.shields.io/badge/Built%20With-Kotlin%20%26%20Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin & Jetpack Compose" />
    <img src="https://img.shields.io/badge/Privacy-100%25%20On--Device-0EA5E9" alt="100% On-Device" />
  </p>

  <p>
    <a href="#-download--install">Download APK</a> •
    <a href="#-features">Features</a> •
    <a href="#-signal-processing-pipeline">rPPG Engine</a> •
    <a href="#-tech-stack">Tech Stack</a> •
    <a href="#-build-from-source">Build</a>
  </p>
</div>

<p align="center">
  <img src="app/src/main/res/drawable/img_rppg_banner.jpg" alt="PulseLens Optical Biometric Preview" width="720" />
</p>

---

**PulseLens** measures **Heart Rate (BPM)**, **Respiratory Rate (BrPM)**, **Blood Oxygen Saturation (SpO₂)**, **Heart Rate Variability (HRV)**, and **Perfusion Index (PI)** directly on your Android device using your phone's camera—completely offline, with zero cloud uploads.

## ✨ Features

- **Dual Capture Modes**
  - **Facial rPPG (Contactless):** Uses the front or rear camera with automatic 468-point face mesh tracking across forehead and cheek regions.
  - **Contact Fingertip PPG:** Uses the rear camera + hardware LED torch for high-SNR fingertip photoplethysmography.
- **Real-Time Live Telemetry & Charts**
  - **Waveforms:** Smooth Blood Volume Pulse (BVP) with systolic peak markers and Respiratory modulation waveform.
  - **FFT Spectrum:** Live frequency-domain power spectrum separating respiratory (`0.12–0.60 Hz`) and cardiac (`0.72–3.20 Hz`) bands.
  - **HRV & Poincaré:** Live `RMSSD`, `SDNN`, `pNN50`, `LF/HF` autonomic balance, Readiness Score, and beat-to-beat Poincaré scatter plot.
  - **Session Trends:** Live HR, RR, and SpO₂ trend progression over the scan.
- **Guided Breathing Pacer:** Optional animated 6-breaths/minute coherence pacer during scans.
- **SpO₂ Reference Calibration:** Calibrate the optical Ratio-of-Ratios offset against a dedicated pulse oximeter.
- **Private Local History & Exports:**
  - Persistent on-device **Room** database with session tags (`Resting`, `Morning Baseline`, `Post-Workout`, etc.) and notes.
  - One-tap export and sharing as **PDF Clinical-Style Summary**, **CSV**, or **JSON**.
  - Optional **Android Health Connect** sync for Heart Rate, Respiratory Rate, and Oxygen Saturation.
- **Modern Material 3 UI:** Edge-to-edge layout, Dark / Light / System themes, and adaptive phone + tablet Navigation Rail support.

---

## 🧠 Signal Processing Pipeline

1. **ROI Tracking & Skin Masking:** 468-landmark **ML Kit Face Mesh** locks onto Forehead, Left Cheek, and Right Cheek ROIs (with Android `FaceDetector` fallback) and applies **YCbCr chrominance skin-tone filtering** to reject hair, brows, and glare.
2. **Camera2 Optical Stabilization:** Applies hardware **AE/AWB Lock**, targets fixed 30 FPS, and requests linear ISP bypass (disabling sharpening, noise reduction, and non-linear tone mapping where supported).
3. **Multi-ROI POS + CHROM Ensemble:** Extracts pulse signals per ROI using both **POS** (Plane-Orthogonal-to-Skin) and **CHROM** (Chrominance) projections, aligned in polarity and blended by spectral SNR.
4. **IMU Adaptive Noise Cancellation:** Uses live accelerometer and gyroscope motion energy in a **6-tap NLMS adaptive filter** to attenuate head/hand motion artifacts.
5. **Spectral & Time-Domain Analytics:**
   - **Heart Rate:** Zero-phase Butterworth bandpass + harmonic-suppressed FFT + **1D Kalman tracker**.
   - **HRV & RSA:** Parabolic sub-frame systolic peak interpolation (`~250 Hz` effective timing precision) for time-domain HRV and 4 Hz tachogram FFT for **LF/HF** and **Respiratory Sinus Arrhythmia (RSA)**.
   - **Respiration & SpO₂:** Dual-source baseline + RSA respiration rate, and Perfusion-Index-gated **Quadratic Ratio-of-Ratios SpO₂** estimation.

---

## 📲 Download & Install

### Option 1: From GitHub Releases (Direct APK)
1. Open the [**Releases**](https://github.com/himadri2001/Pulse/releases) page on this repository.
2. Download the latest `PulseLens-*.apk` file onto your Android phone.
3. Tap the APK to install *(allow **Install unknown apps** if prompted by Android)*.

> **Maintainer note:** To publish a new Release directly from GitHub, open **Actions → Publish APK Release → Run workflow** (or push a version tag like `v1.0.0`).

### Option 2: From GitHub Actions (Latest Debug Build)
1. Go to the [**Actions**](https://github.com/himadri2001/Pulse/actions/workflows/build-apk.yml) tab and select the latest green **Build Debug APK** run.
2. Scroll to **Artifacts** and download **`PulseLens-debug-apk`**.
3. Extract the zip on your device and install `app-debug.apk`.

---

## 🛠 Tech Stack

| Layer | Technology |
| :--- | :--- |
| **UI & Navigation** | Kotlin, Jetpack Compose, Material 3, Navigation Compose, Edge-to-Edge |
| **Camera & Vision** | CameraX (`camera2`, `core`, `lifecycle`, `view`), Camera2 Interop, ML Kit Face Mesh |
| **Signal & Sensors** | Pure-Kotlin DSP (Butterworth, FFT, NLMS, Kalman), `SensorManager` IMU |
| **Persistence & Export** | Room (`ksp`), Preferences DataStore, Android `PdfDocument`, `FileProvider`, Health Connect |
| **Testing** | JUnit4, Kotlin Coroutines Test, Robolectric, Compose UI Test |

---

## 💻 Build from Source

```bash
git clone https://github.com/himadri2001/Pulse.git
cd Pulse
./gradlew :app:assembleDebug
```

Run unit and Robolectric UI tests:

```bash
./gradlew :app:testDebugUnitTest
```

Requires **JDK 17+** and **Android SDK 36**.

---

## ⚠️ Wellness Disclaimer

PulseLens is intended strictly for **general wellness, fitness, and educational research purposes**. It is **not** a medical device and must not be used to diagnose, treat, cure, or prevent any disease or medical condition. Always consult a qualified healthcare professional and use a certified medical pulse oximeter or ECG for clinical decisions.
