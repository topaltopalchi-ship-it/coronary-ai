import argparse
import base64
import json
import os
from pathlib import Path

from google.oauth2 import service_account
from googleapiclient.discovery import build
from googleapiclient.http import MediaFileUpload

SCOPES = ["https://www.googleapis.com/auth/drive"]
RESULTS_FOLDER_ID = "1ji9rEWcWgVv_wdGj1_WK2IFxT-khKE_k"


def make_drive_client():
    encoded = os.environ.get("GDRIVE_SERVICE_ACCOUNT_JSON_B64", "").strip()
    if not encoded:
        raise SystemExit("MISSING_SECRET: GDRIVE_SERVICE_ACCOUNT_JSON_B64")
    try:
        info = json.loads(base64.b64decode(encoded, validate=True).decode("utf-8"))
        credentials = service_account.Credentials.from_service_account_info(info, scopes=SCOPES)
    except Exception as exc:
        raise SystemExit(f"INVALID_SERVICE_ACCOUNT_SECRET: {type(exc).__name__}") from exc
    return build("drive", "v3", credentials=credentials, cache_discovery=False)


def upload_file(drive, path: Path):
    # Replace an older result with the same name to avoid ambiguous duplicates.
    response = drive.files().list(
        q=f"'{RESULTS_FOLDER_ID}' in parents and name='{path.name}' and trashed=false",
        fields="files(id,name)",
        pageSize=100,
        supportsAllDrives=True,
        includeItemsFromAllDrives=True,
    ).execute()
    for old in response.get("files", []):
        drive.files().update(
            fileId=old["id"],
            body={"trashed": True},
            supportsAllDrives=True,
        ).execute()

    media = MediaFileUpload(str(path), resumable=True)
    created = drive.files().create(
        body={"name": path.name, "parents": [RESULTS_FOLDER_ID]},
        media_body=media,
        fields="id,name,size,webViewLink",
        supportsAllDrives=True,
    ).execute()
    print(f"DRIVE_UPLOAD_OK name={created.get('name')} id={created.get('id')} size={created.get('size')}", flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="outputs")
    args = parser.parse_args()
    output = Path(args.output)
    required = [output / "stenosis_unet_best.pth", output / "metrics.json"]
    missing = [str(p) for p in required if not p.is_file()]
    if missing:
        raise SystemExit("MISSING_OUTPUT_FILES: " + ", ".join(missing))

    drive = make_drive_client()
    for path in required:
        upload_file(drive, path)
    print("DRIVE_RESULTS_UPLOAD_COMPLETED", flush=True)


if __name__ == "__main__":
    main()
