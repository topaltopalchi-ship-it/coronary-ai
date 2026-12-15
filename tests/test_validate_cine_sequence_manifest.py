import json, tempfile, unittest
from pathlib import Path
from training.validate_cine_sequence_manifest import SCHEMA, validate

H="a"*64
E={"intimal_flap":False,"false_lumen":False,"extravascular_contrast":False,"systolic_compression":False,"diastolic_release":False}
def row(i,t,**kw):
    d={"schema":SCHEMA,"version":1,"sequence_id":"s1","case_id":"c1","patient_group_id":"p1","split":"train","complication_type":"dissection","source_id":"src","source_sha256":H,"source_path":"source/study.dcm","view_identifier":"LAO-cranial","frame_index":i,"timestamp_ms":t,"frame_path":f"frames/{i}.png","frame_sha256":H,"width":640,"height":480,"cardiac_phase":"unknown","temporal_evidence":dict(E),"governance_reference":"approval-1","deidentified":True}
    d.update(kw); return d
class CineManifestTests(unittest.TestCase):
    def run_rows(self,rows,tmp):
        p=Path(tmp)/"m.jsonl"; p.write_text("".join(json.dumps(x)+"\n" for x in rows)); return validate(p)
    def test_valid(self):
        with tempfile.TemporaryDirectory() as t: self.assertTrue(self.run_rows([row(0,0),row(1,33)],t)["valid"])
    def test_non_monotonic_time(self):
        with tempfile.TemporaryDirectory() as t: self.assertFalse(self.run_rows([row(0,33),row(1,0)],t)["valid"])
    def test_duplicate_frame(self):
        with tempfile.TemporaryDirectory() as t: self.assertFalse(self.run_rows([row(0,0),row(0,33)],t)["valid"])
    def test_mixed_view(self):
        with tempfile.TemporaryDirectory() as t: self.assertFalse(self.run_rows([row(0,0),row(1,33,view_identifier="RAO")],t)["valid"])
    def test_boolean_timestamp_rejected(self):
        with tempfile.TemporaryDirectory() as t: self.assertFalse(self.run_rows([row(0,0),row(1,True)],t)["valid"])
    def test_single_frame_rejected(self):
        with tempfile.TemporaryDirectory() as t: self.assertFalse(self.run_rows([row(0,0)],t)["valid"])
    def test_bridge_requires_both_phases_and_evidence(self):
        a=row(0,0,complication_type="myocardial_bridge",cardiac_phase="systole",temporal_evidence={**E,"systolic_compression":True})
        b=row(1,33,complication_type="myocardial_bridge",cardiac_phase="diastole",temporal_evidence={**E,"diastolic_release":True})
        with tempfile.TemporaryDirectory() as t: self.assertTrue(self.run_rows([a,b],t)["valid"])
    def test_perforation_requires_extravascular_contrast(self):
        a=row(0,0,complication_type="perforation"); b=row(1,33,complication_type="perforation",temporal_evidence={**E,"extravascular_contrast":True})
        with tempfile.TemporaryDirectory() as t: self.assertTrue(self.run_rows([a,b],t)["valid"])
    def test_patient_split_leakage(self):
        a=row(0,0); b=row(0,0,sequence_id="s2",case_id="c2",split="test")
        with tempfile.TemporaryDirectory() as t: self.assertFalse(self.run_rows([a,row(1,33),b],t)["valid"])
if __name__=="__main__": unittest.main()
