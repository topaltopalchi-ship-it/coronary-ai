import os
from google.oauth2.credentials import Credentials
from googleapiclient.discovery import build

FOLDER_ID = "1ji9rEWcWgVv_wdGj1_WK2IFxT-khKE_k"
SCOPES = ["https://www.googleapis.com/auth/drive"]

required = ["GDRIVE_OAUTH_CLIENT_ID", "GDRIVE_OAUTH_CLIENT_SECRET", "GDRIVE_OAUTH_REFRESH_TOKEN"]
missing = [name for name in required if not os.environ.get(name, "").strip()]
if missing:
    raise SystemExit("MISSING_GITHUB_SECRETS: " + ", ".join(missing))

creds = Credentials(
    token=None,
    refresh_token=os.environ["GDRIVE_OAUTH_REFRESH_TOKEN"].strip(),
    token_uri="https://oauth2.googleapis.com/token",
    client_id=os.environ["GDRIVE_OAUTH_CLIENT_ID"].strip(),
    client_secret=os.environ["GDRIVE_OAUTH_CLIENT_SECRET"].strip(),
    scopes=SCOPES,
)
drive = build("drive", "v3", credentials=creds, cache_discovery=False)
folder = drive.files().get(
    fileId=FOLDER_ID, fields="id,name,mimeType", supportsAllDrives=True
).execute()
if folder.get("mimeType") != "application/vnd.google-apps.folder":
    raise SystemExit("RESULTS_TARGET_IS_NOT_A_FOLDER")
items = drive.files().list(
    q=f"'{FOLDER_ID}' in parents and trashed=false",
    fields="files(id,name,mimeType)",
    pageSize=10,
    supportsAllDrives=True,
    includeItemsFromAllDrives=True,
).execute().get("files", [])
print(f"OAUTH_DRIVE_ACCESS_OK folder={folder.get('name')} visible_items={len(items)}", flush=True)
