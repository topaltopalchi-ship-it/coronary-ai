import argparse
import os
from pathlib import Path

from google.oauth2.credentials import Credentials
from googleapiclient.discovery import build
from googleapiclient.http import MediaIoBaseDownload
import io

SCOPES = ["https://www.googleapis.com/auth/drive"]
RESULTS_FOLDER_ID = "1ji9rEWcWgVv_wdGj1_WK2IFxT-khKE_k"


def drive_client():
    values = {
        "GDRIVE_OAUTH_CLIENT_ID": os.environ.get("GDRIVE_OAUTH_CLIENT_ID", "").strip(),
        "GDRIVE_OAUTH_CLIENT_SECRET": os.environ.get("GDRIVE_OAUTH_CLIENT_SECRET", "").strip(),
        "GDRIVE_OAUTH_REFRESH_TOKEN": os.environ.get("GDRIVE_OAUTH_REFRESH_TOKEN", "").strip(),
    }
    missing = [key for key, value in values.items() if not value]
    if missing:
        raise SystemExit("MISSING_GITHUB_SECRETS: " + ", ".join(missing))
    credentials = Credentials(
        token=None,
        refresh_token=values["GDRIVE_OAUTH_REFRESH_TOKEN"],
        token_uri="https://oauth2.googleapis.com/token",
        client_id=values["GDRIVE_OAUTH_CLIENT_ID"],
        client_secret=values["GDRIVE_OAUTH_CLIENT_SECRET"],
        scopes=SCOPES,
    )
    return build("drive", "v3", credentials=credentials, cache_discovery=False)


def download_latest(drive, name, destination):
    response = drive.files().list(
        q=f"'{RESULTS_FOLDER_ID}' in parents and name='{name}' and trashed=false",
        orderBy="modifiedTime desc",
        pageSize=10,
        fields="files(id,name,modifiedTime)",
        supportsAllDrives=True,
        includeItemsFromAllDrives=True,
    ).execute()
    matches = response.get("files", [])
    if not matches:
        raise SystemExit(f"DRIVE_RESULT_NOT_FOUND: {name}")
    file_id = matches[0]["id"]
    request = drive.files().get_media(fileId=file_id, supportsAllDrives=True)
    with Path(destination).open("wb") as handle:
        downloader = MediaIoBaseDownload(handle, request)
        done = False
        while not done:
            status, done = downloader.next_chunk()
            if status:
                print(f"DOWNLOAD_PROGRESS name={name} percent={int(status.progress() * 100)}", flush=True)
    print(f"DRIVE_DOWNLOAD_OK name={name} id={file_id}", flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="outputs")
    args = parser.parse_args()
    output = Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    drive = drive_client()
    download_latest(drive, "stenosis_unet_best.pth", output / "stenosis_unet_best.pth")
    download_latest(drive, "metrics.json", output / "metrics.json")
    print("DRIVE_RESULTS_DOWNLOAD_COMPLETED", flush=True)


if __name__ == "__main__":
    main()
