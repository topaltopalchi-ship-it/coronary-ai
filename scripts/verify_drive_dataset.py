import base64
import json
import os

from google.oauth2 import service_account
from googleapiclient.discovery import build

FOLDER_ID = "1PE9IT-vRQmbQ0wZSujiFMtvnffrxWvKq"
SCOPES = ["https://www.googleapis.com/auth/drive.readonly"]

encoded = os.environ.get("GDRIVE_SERVICE_ACCOUNT_JSON_B64", "").strip()
if not encoded:
    raise SystemExit("MISSING_SECRET: Add GDRIVE_SERVICE_ACCOUNT_JSON_B64 in GitHub Actions secrets.")

try:
    raw = base64.b64decode(encoded, validate=True)
    info = json.loads(raw.decode("utf-8"))
    if not isinstance(info, dict) or "private_key" not in info or "client_email" not in info:
        raise ValueError("Required service-account fields are missing.")
except Exception as exc:
    raise SystemExit(f"INVALID_SERVICE_ACCOUNT_SECRET: Base64 or JSON is invalid ({type(exc).__name__}). Recreate the secret from the original downloaded JSON file.") from exc

credentials = service_account.Credentials.from_service_account_info(info, scopes=SCOPES)
drive = build("drive", "v3", credentials=credentials, cache_discovery=False)

def list_children(parent_id):
    items, token = [], None
    while True:
        response = drive.files().list(
            q=f"'{parent_id}' in parents and trashed=false",
            fields="nextPageToken, files(id,name,mimeType,size)",
            pageSize=1000,
            pageToken=token,
            supportsAllDrives=True,
            includeItemsFromAllDrives=True,
        ).execute()
        items.extend(response.get("files", []))
        token = response.get("nextPageToken")
        if not token:
            return items

try:
    root = list_children(FOLDER_ID)
except Exception as exc:
    raise SystemExit(f"DRIVE_ACCESS_FAILED: {type(exc).__name__}: {exc}") from exc

print("DRIVE_ACCESS_OK")
for item in sorted(root, key=lambda x: x["name"]):
    kind = "FOLDER" if item["mimeType"] == "application/vnd.google-apps.folder" else "FILE"
    print(f"{kind}\\t{item['name']}\\t{item['id']}")
expected = {"train", "val", "test", "stenosis_manifest.csv"}
found = {x["name"] for x in root}
missing = expected - found
if missing:
    raise SystemExit("DATASET_LAYOUT_INCOMPLETE: missing " + ", ".join(sorted(missing)))
print("DATASET_ROOT_LAYOUT_OK")
