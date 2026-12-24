# YumekoVP Security Architecture

## Cryptographic Design

1. **Key Hierarchy:**
   - **Android Keystore Master Key (`yumeko_vp_master_key`)**: Hardware-backed AES-256-GCM key generated inside Android Keystore.
   - **Vault Data Key**: Randomly generated 256-bit AES key wrapped by the Keystore Master Key and stored in `SharedPreferences`.
   - **User PIN Verification**: `PBKDF2WithHmacSHA256` with `120,000` iterations and a 16-byte `SecureRandom` salt. Constant-time comparison (`MessageDigest.isEqual`) prevents timing side-channels.

2. **Seekable Chunked AES-256-GCM (`YMKV` Format):**
   - Header (`32 bytes`): `"YMKV"` magic + version (`1`) + chunk size (`65536`) + plaintext length (`int64`) + `12-byte` base nonce.
   - Chunk `i` (`0..N-1`): Encrypted with `IV = baseNonce XOR littleEndian64(i)` and `AAD = littleEndian64(i)`.
   - Binding `i` in both IV and AAD prevents chunk reordering, truncation, or bit-flipping attacks.

3. **Zero-Plaintext Playback:**
   - `EncryptedVaultStreamServer` binds strictly to `127.0.0.1` on an ephemeral OS port (`0`) and requires a per-session 192-bit random `token` query parameter.
   - HTTP `Range` requests decrypt only the required `64 KiB` chunks in RAM and stream them directly to the embedded Yumeko Video Player V2.0 WebView.

4. **Surface & Backup Hardening:**
   - `FLAG_SECURE` prevents screenshots, screen recordings, and Android Recent Apps thumbnails.
   - `android:allowBackup="false"` and `data_extraction_rules.xml` disable cloud/device backups of vault files.
   - `.nomedia` prevents Android MediaStore from indexing the `vault/` and `thumbs/` directories.
