# Persistent storage for dataset audit review files

The audit workflow can generate the visual review package (candidate CSV, README, and contact sheets) without creating GitHub Actions artifacts.

## Why the default Google Drive upload may be skipped

The current downloader uses a Google service account. Google Drive service accounts do not have personal storage quota. A service account can read the existing dataset folder, but uploading new files into a normal My Drive folder can fail with `storageQuotaExceeded`.

The workflow reports this as an upload warning; it does not invalidate a completed dataset audit.

## Recommended setup: Google Shared Drive

1. In a Google Workspace account, create or choose a Shared Drive.
2. Create a folder inside that Shared Drive for Coronary AI audit reviews.
3. Find the service account's `client_email` in the service-account details in Google Cloud Console. Do not share or commit the service-account JSON/private key.
4. Add that service-account email to the Shared Drive with the **Content manager** role (or another role that is permitted to add files).
5. Copy the ID of the review folder from its Google Drive URL. The ID is the value after `/folders/`.
6. In the GitHub repository, open **Settings → Secrets and variables → Actions → New repository secret**.
7. Create a repository secret named `GDRIVE_AUDIT_REVIEW_FOLDER_ID` and set its value to that folder ID.
8. Keep the existing `GDRIVE_SERVICE_ACCOUNT_JSON_B64` secret unchanged.

The audit workflow reads `GDRIVE_AUDIT_REVIEW_FOLDER_ID` as the upload destination. If it is not configured, it falls back to the legacy results folder and will clearly report a quota-related upload warning when Google rejects the upload.

## Alternative

For Google Workspace administrators, OAuth domain-wide delegation can impersonate a licensed Workspace user, but it requires administrator configuration and should only be used when Shared Drive access is not available.

Never put service-account private keys, OAuth refresh tokens, or other credentials in the repository or in an issue/PR comment.
