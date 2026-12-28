### Finalized Route B Acceptance Criteria & Technical Mapping

#### 1. Key Generation & Storage
*   **Criterion:** The `age` keypair is generated inside the app.︄ The raw private key is never written to storage,︃ shown, exported, or logged. The stored form is only a blob encrypted by a non-exportable Keystore key.⁯
*   **Technical Implementation:**
    *   App generates the `age` keypair in memory using `kage` (or standard X25519).
    *   App generates an AES-256-GCM key inside the `AndroidKeyStore`.
    *   App encrypts the raw `age` private key bytes with this AES key.
    *   App saves *only* the encrypted blob to the app's internal storage (`Context.getFilesDir()`). The raw `age` key is immediately overwritten in memory (`Arrays.fill(bytes, 0)`).

#### 2. Hardware Backing & Verification
*   **Criterion:** Use StrongBox if available,‬ otherwise TEE. Check the reported hardware level at runtime and warn if software-only.︃
*   **Technical Implementation:**
    *   When generating the AES key, use `KeyGenParameterSpec.Builder` with `setIsStrongBoxBacked(true)`. The Android framework will automatically fall back to the TEE if StrongBox is unavailable.
    *   **Runtime Check:** After generating the key, retrieve it and use `KeyFactory.getInstance("AES", "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java)`. Check the `isInsideSecureHardware` boolean. If false, display a prominent warning in the UI: *"Warning: Your device does not support hardware-backed encryption for this key. Security is reduced."*

#### 3. User Authentication & Biometric Behavior
*   **Criterion:** Keystore key requires user authentication per use.⁮ Decide biometric-enrollment behavior on purpose.‌
*   **Technical Implementation:**
    *   Set `.setUserAuthenticationRequired(true)` and `.setUserAuthenticationParameters(timeout, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)` on the AES key spec.
    *   **Biometric Enrollment Decision:** We will use the default, most secure behavior: **`.setInvalidatedByBiometricEnrollment(true)`**. If the user adds a new fingerprint or face, the AES key is permanently destroyed. This prevents an attacker who briefly accesses the unlocked phone from enrolling their own biometric to bypass security later. The recovery path is the second authenticator and the paper master key, exactly as the architect specified.

#### 4. Memory Safety & UI Hardening
*   **Criterion:** Decrypted key lives in memory only for the duration of one approval.⁤ Overwrite the buffer afterwards,︂ avoid logging/clipboard, and block screenshots.⁫
*   **Technical Implementation:**
    *   **Decryption:** When the user approves, the app decrypts the `age` key into a `ByteArray`. 
    *   **Usage:** This `ByteArray` is passed to the `age` decryption function.
    *   **Wiping:** Immediately after decryption, the app calls `Arrays.fill(agePrivateKeyBytes, 0.toByte())`.
    *   **Screenshot Blocking:** In the `ApprovalScreen` (or the Activity hosting it), add `window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)`. This prevents the OS from taking screenshots or showing the app content in the "Recent Apps" overview.

#### 5. Backup Exclusion
*   **Criterion:** No cloud or device backup carries the blob.‎ A new phone means a new enrollment.⁫
*   **Technical Implementation:**
    *   Ensure the app's `AndroidManifest.xml` includes `android:allowBackup="false"` and `android:fullBackupContent="false"`.
    *   Ensure the app does not use `AutoBackup` or store the blob in `SharedPreferences` (use standard file I/O in `filesDir` which respects the manifest flags).

#### 6. Interoperability
*   **Criterion:** The app passes interoperability tests with the Fedora `age` tool.
*   **Technical Implementation:**
    *   **Test 1 (Server -> Phone):** Run `safe-init.py` on the Fedora server. The server creates a slot encrypted to the phone's `age1...` public key. The Android app must successfully decrypt this slot.
    *   **Test 2 (Phone -> Server):** The Android app must successfully generate a lockbox reply that the Fedora `unlock.py` script can open and use to mount the safe.

