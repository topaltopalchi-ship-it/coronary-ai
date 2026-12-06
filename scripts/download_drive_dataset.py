import argparse
import base64
import io
import json
import os
import time
from pathlib import Path

from google.auth.exceptions import TransportError
from google.oauth2 import service_account
from googleapiclient.discovery import build
from googleapiclient.errors import HttpError
from googleapiclient.http import MediaIoBaseDownload

FOLDER_ID = "1PE9IT-vRQmbQ0wZSujiFMtvnffrxWvKq"
FOLDER_MIME = "application/vnd.google-apps.folder"
SCOPES = ["https://www.googleapis.com/auth/drive"]
DOWNLOAD_ATTEMPTS = 5
CHUNK_SIZE = 4 * 1024 * 1024
RETRYABLE_HTTP_STATUSES = {429, 500, 502, 503, 504}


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


def list_children(drive, folder_id):
    items = []
    token = None
    while True:
        response = drive.files().list(
            q=f"'{folder_id}' in parents and trashed=false",
            fields="nextPageToken,files(id,name,mimeType,size)",
            pageSize=1000,
            pageToken=token,
            supportsAllDrives=True,
            includeItemsFromAllDrives=True,
        ).execute(num_retries=5)
        items.extend(response.get("files", []))
        token = response.get("nextPageToken")
        if not token:
            return items


def is_retryable(exc):
    if isinstance(exc, HttpError):
        return getattr(getattr(exc, "resp", None), "status", None) in RETRYABLE_HTTP_STATUSES
    return isinstance(exc, (TransportError, TimeoutError, ConnectionError, OSError))


def download_file(drive, file_id, destination, expected_size=None):
    destination.parent.mkdir(parents=True, exist_ok=True)
    partial = destination.with_name(destination.name + ".part")

    # Reuse a complete file from an earlier step/retry when its Drive size is known.
    if destination.exists() and expected_size is not None:
        if destination.stat().st_size == int(expected_size):
            print(f"ALREADY_DOWNLOADED {destination.name}", flush=True)
            return
        destination.unlink()

    for attempt in range(1, DOWNLOAD_ATTEMPTS + 1):
        try:
            if partial.exists():
                partial.unlink()
            request = drive.files().get_media(fileId=file_id, supportsAllDrives=True)
            with partial.open("wb") as handle:
                downloader = MediaIoBaseDownload(handle, request, chunksize=CHUNK_SIZE)
                done = False
                while not done:
                    status, done = downloader.next_chunk(num_retries=3)
                    if status:
                        print(
                            f"DOWNLOADING {destination.name}: {int(status.progress() * 100)}% "
                            f"(attempt {attempt}/{DOWNLOAD_ATTEMPTS})",
                            flush=True,
                        )

            actual_size = partial.stat().st_size
            if expected_size is not None and actual_size != int(expected_size):
                raise IOError(
                    f"SIZE_MISMATCH for {destination.name}: "
                    f"expected {expected_size} bytes, got {actual_size}"
                )
            partial.replace(destination)
            print(f"DOWNLOADED {destination.name}: {actual_size} bytes", flush=True)
            return
        except Exception as exc:
            if partial.exists():
                partial.unlink()
            if attempt >= DOWNLOAD_ATTEMPTS or not is_retryable(exc):
                raise
            delay = min(60, 2 ** (attempt - 1) * 5)
            print(
                f"RETRYABLE_DOWNLOAD_ERROR {destination.name}: "
                f"{type(exc).__name__}; retrying in {delay}s "
                f"({attempt}/{DOWNLOAD_ATTEMPTS})",
                flush=True,
            )
            time.sleep(delay)


def download_folder(drive, folder_id, local_dir):
    local_dir.mkdir(parents=True, exist_ok=True)
    children = list_children(drive, folder_id)
    for item in sorted(children, key=lambda x: x["name"]):
        target = local_dir / item["name"]
        if item["mimeType"] == FOLDER_MIME:
            download_folder(drive, item["id"], target)
        else:
            download_file(drive, item["id"], target, item.get("size"))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="data/stenosis_binary_dataset")
    args = parser.parse_args()
    drive = make_drive_client()
    output = Path(args.output)
    children = list_children(drive, FOLDER_ID)
    names = {item["name"]: item for item in children}
    required = {"train", "val", "test", "stenosis_manifest.csv"}
    missing = required - set(names)
    if missing:
        raise SystemExit("DATASET_LAYOUT_INCOMPLETE: " + ", ".join(sorted(missing)))

    for split in ("train", "val", "test"):
        item = names[split]
        if item["mimeType"] != FOLDER_MIME:
            raise SystemExit(f"EXPECTED_FOLDER: {split}")
        download_folder(drive, item["id"], output / split)

    manifest = names["stenosis_manifest.csv"]
    download_file(drive, manifest["id"], output / "stenosis_manifest.csv", manifest.get("size"))
    print(f"DATASET_DOWNLOAD_COMPLETED: {output}", flush=True)


if __name__ == "__main__":
    main()
