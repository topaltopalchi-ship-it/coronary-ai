import argparse
import base64
import json
import os
from pathlib import Path

import httplib2
from google_auth_httplib2 import AuthorizedHttp
from google.oauth2 import service_account
from googleapiclient.discovery import build
from googleapiclient.http import MediaFileUpload

SCOPES = ["https://www.googleapis.com/auth/drive"]
RESULTS_FOLDER_ID = "1ji9rEWcWgVv_wdGj1_WK2IFxT-khKE_k"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--directory", default="outputs/dataset_audit_review")
    parser.add_argument("--run-id", required=True)
    args = parser.parse_args()

    encoded = os.environ.get("GDRIVE_SERVICE_ACCOUNT_JSON_B64", "").strip()
    if not encoded:
        raise SystemExit("MISSING_SECRET: GDRIVE_SERVICE_ACCOUNT_JSON_B64")
    info = json.loads(base64.b64decode(encoded, validate=True).decode("utf-8"))
    credentials = service_account.Credentials.from_service_account_info(info, scopes=SCOPES)
    drive = build("drive", "v3",
                  http=AuthorizedHttp(credentials, http=httplib2.Http(timeout=60)),
                  cache_discovery=False)

    folder_name = f"dataset-audit-review-{args.run_id}"
    folder = drive.files().create(
        body={"name": folder_name, "mimeType": "application/vnd.google-apps.folder",
              "parents": [RESULTS_FOLDER_ID]},
        fields="id,name,webViewLink",
        supportsAllDrives=True,
    ).execute()
    folder_id = folder["id"]
    print(f"REVIEW_FOLDER_URL=https://drive.google.com/drive/folders/{folder_id}", flush=True)

    files = sorted(p for p in Path(args.directory).iterdir() if p.is_file())
    for path in files:
        media = MediaFileUpload(str(path), resumable=True)
        created = drive.files().create(
            body={"name": path.name, "parents": [folder_id]},
            media_body=media,
            fields="id,name,size",
            supportsAllDrives=True,
        ).execute()
        print(f"UPLOADED {created.get('name')} size={created.get('size')}", flush=True)
    print(f"DRIVE_REVIEW_UPLOAD_COMPLETED files={len(files)}", flush=True)


if __name__ == "__main__":
    main()
