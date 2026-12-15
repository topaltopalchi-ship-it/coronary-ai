#!/usr/bin/env python3
"""Validate a local Cine sequence manifest without deriving a diagnosis."""
import argparse, hashlib, json, re
from collections import defaultdict
from pathlib import Path, PurePosixPath

SCHEMA="coronary-ai.cine-sequence-manifest"
SHA256=re.compile(r"^[a-f0-9]{64}$")
PHASES={"systole","diastole","unknown"}
SPLITS={"train","val","test","excluded"}
TYPES={"dissection","perforation","myocardial_bridge"}
EVIDENCE_KEYS={"intimal_flap","false_lumen","extravascular_contrast","systolic_compression","diastolic_release"}
REQUIRED={"schema","version","sequence_id","case_id","patient_group_id","split","complication_type","source_id","source_sha256","source_path","view_identifier","frame_index","timestamp_ms","frame_path","frame_sha256","width","height","cardiac_phase","temporal_evidence","governance_reference","deidentified"}

def safe_relative(value, field):
    if not isinstance(value,str) or not value.strip() or "\\\\" in value:
        raise ValueError(f"{field} must be a non-empty POSIX relative path")
    path=PurePosixPath(value)
    if path.is_absolute() or any(p in {"",".",".."} for p in path.parts):
        raise ValueError(f"{field} must not be absolute or traverse directories")
    return value

def file_hash(path):
    digest=hashlib.sha256()
    with Path(path).open("rb") as stream:
        for chunk in iter(lambda:stream.read(1024*1024),b""): digest.update(chunk)
    return digest.hexdigest()

def validate(manifest_path, asset_root=None, verify_hashes=False):
    issues=[]; sequences=defaultdict(list)
    try:
        with Path(manifest_path).open("r",encoding="utf-8") as stream:
            for line_no,raw in enumerate(stream,1):
                if not raw.strip(): continue
                try:
                    row=json.loads(raw)
                    if not isinstance(row,dict) or set(row)!=REQUIRED: raise ValueError("record fields do not match exact schema")
                    if row["schema"]!=SCHEMA or type(row["version"]) is not int or row["version"]!=1: raise ValueError("unsupported schema/version")
                    for key in ("sequence_id","case_id","patient_group_id","source_id","view_identifier","governance_reference"):
                        if not isinstance(row[key],str) or not row[key].strip(): raise ValueError(f"{key} must be non-empty")
                    if row["split"] not in SPLITS or row["complication_type"] not in TYPES: raise ValueError("invalid split or complication_type")
                    for key in ("source_sha256","frame_sha256"):
                        if not isinstance(row[key],str) or not SHA256.fullmatch(row[key]): raise ValueError(f"{key} must be lowercase SHA-256")
                    if type(row["frame_index"]) is not int or row["frame_index"]<0: raise ValueError("frame_index must be non-negative integer")
                    if type(row["timestamp_ms"]) not in (int,float) or isinstance(row["timestamp_ms"],bool) or row["timestamp_ms"]<0: raise ValueError("timestamp_ms must be non-negative numeric")
                    for key in ("width","height"):
                        if type(row[key]) is not int or row[key]<=0: raise ValueError(f"{key} must be positive integer")
                    if row["cardiac_phase"] not in PHASES: raise ValueError("invalid cardiac_phase")
                    evidence=row["temporal_evidence"]
                    if not isinstance(evidence,dict) or set(evidence)!=EVIDENCE_KEYS or any(type(v) is not bool for v in evidence.values()):
                        raise ValueError("temporal_evidence must contain exact boolean evidence keys")
                    if row["deidentified"] is not True: raise ValueError("record must be explicitly de-identified")
                    safe_relative(row["source_path"],"source_path"); safe_relative(row["frame_path"],"frame_path")
                    if verify_hashes:
                        if asset_root is None: raise ValueError("asset_root required with verify_hashes")
                        root=Path(asset_root).resolve()
                        for key,expected in (("source_path",row["source_sha256"]),("frame_path",row["frame_sha256"])):
                            candidate=(root / safe_relative(row[key],key)).resolve()
                            if not candidate.is_relative_to(root) or not candidate.is_file(): raise ValueError(f"{key} missing or escapes asset_root")
                            if file_hash(candidate)!=expected: raise ValueError(f"{key} SHA-256 mismatch")
                    sequences[row["sequence_id"]].append(row)
                except (ValueError,TypeError,KeyError,json.JSONDecodeError) as exc: issues.append(f"line {line_no}: {exc}")
    except OSError as exc:
        return {"schema":"coronary-ai.cine-sequence-validation-report","version":1,"valid":False,"issues":[str(exc)],"researchOnly":True,"sequenceCount":0,"frameCount":0,"clinicalDiagnosisEstablished":False}
    case_splits=defaultdict(set); patient_splits=defaultdict(set); valid_frames=0
    for sequence_id,rows in sequences.items():
        first=rows[0]
        invariant=("case_id","patient_group_id","split","complication_type","source_id","source_sha256","source_path","view_identifier")
        if any(any(r[k]!=first[k] for k in invariant) for r in rows[1:]):
            issues.append(f"sequence {sequence_id}: mixed case/source/view/split provenance"); continue
        indices=[r["frame_index"] for r in rows]
        if len(indices)!=len(set(indices)):
            issues.append(f"sequence {sequence_id}: duplicate frame_index"); continue
        ordered=sorted(rows,key=lambda r:r["frame_index"])
        times=[r["timestamp_ms"] for r in ordered]
        if any(b<=a for a,b in zip(times,times[1:])):
            issues.append(f"sequence {sequence_id}: timestamps must strictly increase by frame_index"); continue
        if len(ordered)<2:
            issues.append(f"sequence {sequence_id}: Cine sequence requires at least two frames"); continue
        if first["complication_type"]=="myocardial_bridge":
            phases={r["cardiac_phase"] for r in ordered}
            compression=any(r["temporal_evidence"]["systolic_compression"] for r in ordered)
            release=any(r["temporal_evidence"]["diastolic_release"] for r in ordered)
            if not {"systole","diastole"}.issubset(phases) or not compression or not release:
                issues.append(f"sequence {sequence_id}: bridge research evidence requires systole, diastole, compression, and release"); continue
        if first["complication_type"]=="perforation" and not any(r["temporal_evidence"]["extravascular_contrast"] for r in ordered):
            issues.append(f"sequence {sequence_id}: requires expert-marked extravascular contrast evidence"); continue
        case_splits[first["case_id"]].add(first["split"])
        if first["split"]!="excluded": patient_splits[first["patient_group_id"]].add(first["split"])
        valid_frames+=len(ordered)
    for case_id,splits in case_splits.items():
        if len(splits)>1: issues.append(f"case {case_id}: appears in multiple splits")
    if any(len(s)>1 for s in patient_splits.values()): issues.append("patient-level split leakage detected")
    return {"schema":"coronary-ai.cine-sequence-validation-report","version":1,"valid":not issues,"sequenceCount":len(sequences),"frameCount":valid_frames,"issues":issues,"researchOnly":True,"frameEvidenceConvertedToDiagnosis":False,"clinicalDiagnosisEstablished":False,"treatmentRecommendationGenerated":False}

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest",required=True,type=Path); parser.add_argument("--report",required=True,type=Path)
    parser.add_argument("--asset-root",type=Path); parser.add_argument("--verify-hashes",action="store_true")
    args=parser.parse_args(); report=validate(args.manifest,args.asset_root,args.verify_hashes)
    args.report.parent.mkdir(parents=True,exist_ok=True)
    args.report.write_text(json.dumps(report,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(report,indent=2))
    if not report["valid"]: raise SystemExit(1)

if __name__=="__main__": main()
