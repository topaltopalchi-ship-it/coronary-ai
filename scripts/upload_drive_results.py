import argparse
import os
from pathlib import Path

from google.oauth2.credentials import Credentials
from googleapiclient.discovery import build
from googleapiclient.http import MediaFileUpload

SCOPES = ["https://www.googleapis.com/auth/drive"]
RESULTS_FOLDER_ID = "1ji9rEWcWgVv_wdGj1_WK2IFxT-khKE_k"


def make_drive_client():
    client_id = os.environ.get("GDRIVE_OAUTH_CLIENT_ID", "").strip()
    client_secret = os.environ.get("GDRIVE_OAUTH_CLIENT_SECRET", "").strip()
    refresh_token = os.environ.get("GDRIVE_OAUTH_REFRESH_TOKEN", "").strip()
    missing = [
        name for name, value in [
            ("GDRIVE_OAUTH_CLIENT_ID", client_id),
            ("GDRIVE_OAUTH_CLIENT_SECRET", client_secret),
            ("GDRIVE_OAUTH_REFRESH_TOKEN", refresh_token),
        ] if not value
    ]
    if missing:
        raise SystemExit("MISSING_GITHUB_SECRETS: " + ", ".join(missing))

    credentials = Credentials(
        token=None,
        refresh_token=refresh_token,
        token_uri="https://oauth2.googleapis.com/token",
        client_id=client_id,
        client_secret=client_secret,
        scopes=SCOPES,
    )
    return build("drive", "v3", credentials=credentials, cache_discovery=False)


def upload_file(drive, path: Path, upload_name=None):
    upload_name = upload_name or path.name
    # Replace an older result with the same name to avoid ambiguous duplicates.
    response = drive.files().list(
        q=f"'{RESULTS_FOLDER_ID}' in parents and name='{upload_name}' and trashed=false",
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
        body={"name": upload_name, "parents": [RESULTS_FOLDER_ID]},
        media_body=media,
        fields="id,name,size,webViewLink",
        supportsAllDrives=True,
    ).execute()
    print(f"DRIVE_UPLOAD_OK name={created.get('name')} id={created.get('id')} size={created.get('size')}", flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="outputs")
    parser.add_argument("--reports-only", action="store_true")
    parser.add_argument("--diagnostics-only", action="store_true")
    parser.add_argument("--intensity-only", action="store_true")
    parser.add_argument("--normalization-experiment-only", action="store_true")
    args = parser.parse_args()
    output = Path(args.output)
    modes = sum([args.diagnostics_only, args.reports_only, args.intensity_only, args.normalization_experiment_only])
    if modes > 1:
        raise SystemExit("CHOOSE_ONLY_ONE_UPLOAD_MODE")
    required = (
        [output / "normalization_comparison.json", output / "normalization_comparison.csv",
         output / "baseline" / "metrics.json", output / "baseline" / "best.pth", output / "baseline" / "test_metrics.csv",
         output / "percentile" / "metrics.json", output / "percentile" / "best.pth", output / "percentile" / "test_metrics.csv"]
        if args.normalization_experiment_only else
        [output / "image_intensity_report.csv", output / "image_intensity_report.json"]
        if args.intensity_only else
        [output / "test_error_diagnostics.csv", output / "test_error_diagnostics.json"]
        if args.diagnostics_only else
        [output / "test_visual_report.png", output / "test_sample_metrics.csv"]
        if args.reports_only else
        [output / "stenosis_unet_best.pth", output / "metrics.json",
         output / "test_visual_report.png", output / "test_sample_metrics.csv"]
    )
    missing = [str(p) for p in required if not p.is_file()]
    if missing:
        raise SystemExit("MISSING_OUTPUT_FILES: " + ", ".join(missing))

    drive = make_drive_client()
    if args.normalization_experiment_only:
        names = ["normalization_comparison.json", "normalization_comparison.csv",
                 "baseline_metrics.json", "baseline_checkpoint.pth", "baseline_test_metrics.csv",
                 "percentile_metrics.json", "percentile_checkpoint.pth", "percentile_test_metrics.csv"]
        for path, name in zip(required, names):
            upload_file(drive, path, name)
    else:
        for path in required:
            upload_file(drive, path)
    print("DRIVE_NORMALIZATION_UPLOAD_COMPLETED" if args.normalization_experiment_only else
          "DRIVE_INTENSITY_UPLOAD_COMPLETED" if args.intensity_only else
          "DRIVE_DIAGNOSTICS_UPLOAD_COMPLETED" if args.diagnostics_only else
          "DRIVE_REPORTS_UPLOAD_COMPLETED" if args.reports_only else
          "DRIVE_RESULTS_UPLOAD_COMPLETED", flush=True)


if __name__ == "__main__":
    main()
