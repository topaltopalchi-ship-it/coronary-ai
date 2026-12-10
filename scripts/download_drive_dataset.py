import argparse
import base64
import json
import os
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

import httplib2
from google.auth.exceptions import TransportError
from google_auth_httplib2 import AuthorizedHttp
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
MAX_WORKERS_LIMIT = 8

_thread_local = threading.local()
_service_account_info = None
_progress_lock = threading.Lock()
_downloaded_files = 0


def _build_drive_client(info):
    credentials = service_account.Credentials.from_service_account_info(info, scopes=SCOPES)
    http = AuthorizedHttp(credentials, http=httplib2.Http(timeout=90))
    return build("drive", "v3", http=http, cache_discovery=False)


def make_drive_client():
    global _service_account_info
    encoded = os.environ.get("GDRIVE_SERVICE_ACCOUNT_JSON_B64", "").strip()
    if not encoded:
        raise SystemExit("MISSING_SECRET: GDRIVE_SERVICE_ACCOUNT_JSON_B64")
    try:
        _service_account_info = json.loads(base64.b64decode(encoded, validate=True).decode("utf-8"))
        if not isinstance(_service_account_info, dict) or "private_key" not in _service_account_info:
            raise ValueError("service-account JSON lacks private_key")
        drive = _build_drive_client(_service_account_info)
    except Exception as exc:
        raise SystemExit(f"INVALID_SERVICE_ACCOUNT_SECRET: {type(exc).__name__}") from exc
    print("DRIVE_AUTHENTICATION_OK", flush=True)
    return drive


def _worker_drive_client():
    # googleapiclient/httplib2 clients are not thread-safe; each worker owns one.
    drive = getattr(_thread_local, "drive", None)
    if drive is None:
        if _service_account_info is None:
            raise RuntimeError("Drive credentials were not initialized before worker startup")
        drive = _build_drive_client(_service_account_info)
        _thread_local.drive = drive
    return drive


def list_children(drive, folder_id):
    print(f"DRIVE_LIST_BEGIN folder_id={folder_id}", flush=True)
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
        page_items = response.get("files", [])
        items.extend(page_items)
        print(f"DRIVE_LIST_PAGE items={len(page_items)} total={len(items)}", flush=True)
        token = response.get("nextPageToken")
        if not token:
            print(f"DRIVE_LIST_COMPLETED total={len(items)}", flush=True)
            return items


def is_retryable(exc):
    if isinstance(exc, HttpError):
        return getattr(getattr(exc, "resp", None), "status", None) in RETRYABLE_HTTP_STATUSES
    return isinstance(exc, (TransportError, TimeoutError, ConnectionError, OSError))


def download_file(file_id, destination, expected_size=None):
    global _downloaded_files
    destination.parent.mkdir(parents=True, exist_ok=True)
    partial = destination.with_name(destination.name + ".part")

    if destination.exists() and expected_size is not None:
        if destination.stat().st_size == int(expected_size):
            with _progress_lock:
                _downloaded_files += 1
                print(f"DOWNLOAD_PROGRESS completed={_downloaded_files} file={destination.name} state=already_present", flush=True)
            return
        destination.unlink()

    for attempt in range(1, DOWNLOAD_ATTEMPTS + 1):
        try:
            if partial.exists():
                partial.unlink()
            drive = _worker_drive_client()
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
            with _progress_lock:
                _downloaded_files += 1
                print(f"DOWNLOAD_PROGRESS completed={_downloaded_files} file={destination.name} bytes={actual_size}", flush=True)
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


def download_folder(drive, folder_id, local_dir, workers):
    local_dir.mkdir(parents=True, exist_ok=True)
    print(f"FOLDER_DOWNLOAD_BEGIN name={local_dir.name}", flush=True)
    children = list_children(drive, folder_id)
    print(f"FOLDER_DOWNLOAD_ITEMS name={local_dir.name} count={len(children)}", flush=True)

    folders = []
    files = []
    for item in sorted(children, key=lambda x: x["name"].casefold()):
        if item["mimeType"] == FOLDER_MIME:
            folders.append(item)
        else:
            files.append(item)

    # Download files concurrently with one independent HTTP client per worker.
    failures = []
    if files:
        print(f"FOLDER_FILE_BATCH_BEGIN name={local_dir.name} files={len(files)} workers={workers}", flush=True)
        with ThreadPoolExecutor(max_workers=min(workers, len(files))) as executor:
            futures = {
                executor.submit(
                    download_file,
                    item["id"],
                    local_dir / item["name"],
                    item.get("size"),
                ): item["name"]
                for item in files
            }
            for future in as_completed(futures):
                name = futures[future]
                try:
                    future.result()
                except Exception as exc:
                    failures.append((name, exc))
                    print(f"DOWNLOAD_FAILED file={name} error={type(exc).__name__}: {exc}", flush=True)

    # Traverse subfolders after the current folder's file batch.
    for item in folders:
        download_folder(drive, item["id"], local_dir / item["name"], workers)

    if failures:
        names = ", ".join(name for name, _ in failures[:10])
        raise RuntimeError(f"DOWNLOAD_BATCH_FAILED count={len(failures)} files={names}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="data/stenosis_binary_dataset")
    parser.add_argument(
        "--splits",
        nargs="+",
        choices=("train", "val", "test"),
        default=("train", "val", "test"),
        help="Dataset splits to download; defaults to all splits.",
    )
    parser.add_argument(
        "--workers",
        type=int,
        default=int(os.environ.get("GDRIVE_DOWNLOAD_WORKERS", "4")),
        help="Concurrent file downloads per folder (1-8; default 4).",
    )
    args = parser.parse_args()
    if not 1 <= args.workers <= MAX_WORKERS_LIMIT:
        parser.error(f"--workers must be between 1 and {MAX_WORKERS_LIMIT}")

    global _downloaded_files
    _downloaded_files = 0
    print(f"DATASET_DOWNLOAD_START workers={args.workers}", flush=True)
    drive = make_drive_client()
    output = Path(args.output)
    print("DATASET_ROOT_LIST_BEGIN", flush=True)
    children = list_children(drive, FOLDER_ID)
    names = {item["name"]: item for item in children}
    required = set(args.splits)
    missing = required - set(names)
    if missing:
        raise SystemExit("DATASET_LAYOUT_INCOMPLETE: " + ", ".join(sorted(missing)))

    for split in args.splits:
        item = names[split]
        if item["mimeType"] != FOLDER_MIME:
            raise SystemExit(f"EXPECTED_FOLDER: {split}")
        print(f"STARTING_SPLIT_DOWNLOAD={split}", flush=True)
        download_folder(drive, item["id"], output / split, args.workers)

    if set(args.splits) == {"train", "val", "test"}:
        manifest = names.get("stenosis_manifest.csv")
        if manifest:
            download_file(manifest["id"], output / "stenosis_manifest.csv", manifest.get("size"))

    print(
        f"DATASET_DOWNLOAD_COMPLETED: splits={','.join(args.splits)} "
        f"files={_downloaded_files} output={output}",
        flush=True,
    )


if __name__ == "__main__":
    main()
