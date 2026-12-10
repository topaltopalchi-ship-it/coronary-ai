import argparse
import base64
import json
import os
from pathlib import Path

import httplib2
from google.auth.exceptions import TransportError
from google.auth_httplib2 import AuthorizedHttp
from google.oauth2 import service_account
from googleapiclient.discovery import build
from googleapiclient.errors import HttpError
from googleapiclient.http import MediaFileUpload

SCOPES = ["https://www.googleapis.com/auth/drive"]
RESULTS_FOLDER_ID = "1ji9rEWcWgVv_wdGj1_WK2IFxT-khKE_k"


def publish_summary(message):
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as summary:
            summary.write("\n## Visual review upload status\n\n")
            summary.write(message.rstrip() + "\n")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--directory", default="outputs/dataset_audit_review")
    parser.add_argument("--run-id", required=True)
    args = parser.parse_args()

    directory = Path(args.directory)
    if not directory.is_dir():
        message = f"**Not uploaded:** review directory does not exist: {directory}"
        print(f"REVIEW_UPLOAD_SKIPPED: directory not found: {directory}", flush=True)
        publish_summary(message)
        return

    files = sorted(path for path in directory.iterdir() if path.is_file())
    if not files:
        message = f"**Not uploaded:** review directory is empty: {directory}"
        print(f"REVIEW_UPLOAD_SKIPPED: no review files in {directory}", flush=True)
        publish_summary(message)
        return

    folder_url = None
    uploaded = 0
    try:
        encoded = os.environ.get("GDRIVE_SERVICE_ACCOUNT_JSON_B64", "").strip()
        if not encoded:
            raise ValueError("Missing GDRIVE_SERVICE_ACCOUNT_JSON_B64 secret")

        info = json.loads(base64.b64decode(encoded, validate=True).decode("utf-8"))
        credentials = service_account.Credentials.from_service_account_info(info, scopes=SCOPES)
        drive = build(
            "drive",
            "v3",
            http=AuthorizedHttp(credentials, http=httplib2.Http(timeout=60)),
            cache_discovery=False,
        )

        results_folder_id = os.environ.get("GDRIVE_AUDIT_REVIEW_FOLDER_ID", RESULTS_FOLDER_ID).strip()
        if not results_folder_id:
            raise ValueError("Missing review destination folder ID")

        folder_name = f"dataset-audit-review-{args.run_id}"
        folder = drive.files().create(
            body={
                "name": folder_name,
                "mimeType": "application/vnd.google-apps.folder",
                "parents": [results_folder_id],
            },
            fields="id,name",
            supportsAllDrives=True,
        ).execute()
        folder_id = folder["id"]
        folder_url = f"https://drive.google.com/drive/folders/{folder_id}"
        print(f"REVIEW_FOLDER_URL={folder_url}", flush=True)

        for path in files:
            media = MediaFileUpload(str(path), resumable=True)
            created = drive.files().create(
                body={"name": path.name, "parents": [folder_id]},
                media_body=media,
                fields="id,name,size",
                supportsAllDrives=True,
            ).execute()
            uploaded += 1
            print(f"UPLOADED {created.get('name')} size={created.get('size')}", flush=True)

    except HttpError as exc:
        status = getattr(getattr(exc, "resp", None), "status", "unknown")
        raw = getattr(exc, "content", b"")
        detail = raw.decode("utf-8", errors="replace") if isinstance(raw, bytes) else str(raw)
        quota_block = status == 403 and "storageQuotaExceeded" in detail
        if quota_block:
            reason = (
                "Google Drive rejected the upload because this service account has no storage quota. "
                "The review files were generated successfully, but Google requires a Shared Drive "
                "or OAuth delegation (user impersonation) for persistent uploads."
            )
            print("REVIEW_UPLOAD_BLOCKED: service account has no storage quota", flush=True)
        else:
            reason = f"Google Drive upload failed (HTTP {status}): {detail[:1200]}"
            print(f"REVIEW_UPLOAD_FAILED: {reason}", flush=True)
        location = f"\nCreated review folder (may contain only partial files): {folder_url}" if folder_url else ""
        publish_summary(
            f"**Not fully uploaded:** {uploaded}/{len(files)} review files. {reason}{location}"
        )
        return

    except (TransportError, TimeoutError, ConnectionError, OSError, ValueError, KeyError) as exc:
        reason = f"Upload setup or transport error: {type(exc).__name__}: {exc}"
        print(f"REVIEW_UPLOAD_FAILED: {reason}", flush=True)
        location = f"\nCreated review folder (may contain only partial files): {folder_url}" if folder_url else ""
        publish_summary(
            f"**Not fully uploaded:** {uploaded}/{len(files)} review files. {reason}{location}"
        )
        return

    except Exception as exc:
        # Keep optional review storage failures visible without masking a completed audit.
        reason = f"Unexpected upload error: {type(exc).__name__}"
        print(f"REVIEW_UPLOAD_FAILED: {reason}", flush=True)
        location = f"\nCreated review folder (may contain only partial files): {folder_url}" if folder_url else ""
        publish_summary(
            f"**Not fully uploaded:** {uploaded}/{len(files)} review files. {reason}{location}"
        )
        return

    publish_summary(
        f"**Uploaded successfully:** {uploaded}/{len(files)} review files. "
        f"[Open Google Drive review folder]({folder_url})"
    )
    print(f"DRIVE_REVIEW_UPLOAD_COMPLETED files={uploaded}", flush=True)


if __name__ == "__main__":
    main()
