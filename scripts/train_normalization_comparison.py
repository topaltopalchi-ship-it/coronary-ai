import argparse
import copy
import csv
import json
import random
import os
import tempfile
from pathlib import Path

import numpy as np
from PIL import Image
import torch
import torch.nn as nn
import torch.nn.functional as F
from torch.utils.data import Dataset, DataLoader


def set_seed(seed):
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)
    torch.use_deterministic_algorithms(True)


class StenosisDataset(Dataset):
    def __init__(self, root, split, normalization):
        self.image_dir = root / split / "images"
        self.mask_dir = root / split / "masks"
        images = sorted(self.image_dir.glob("*.png"))
        masks = {p.name.removesuffix("_mask.png") for p in self.mask_dir.glob("*_mask.png")}
        if not images or {p.stem for p in images} != masks:
            raise RuntimeError(f"Invalid image/mask pairs in {split}")
        self.samples = [(p, self.mask_dir / f"{p.stem}_mask.png") for p in images]
        self.normalization = normalization
        print(f"{split.upper()}_SAMPLES={len(self.samples)}", flush=True)

    def __len__(self):
        return len(self.samples)

    def __getitem__(self, index):
        image_path, mask_path = self.samples[index]
        with Image.open(image_path) as im, Image.open(mask_path) as ma:
            if im.size != ma.size:
                raise ValueError(f"Dimension mismatch: {image_path.name}")
            im = im.convert("L").resize((512, 512), Image.Resampling.BILINEAR)
            ma = ma.convert("L").resize((512, 512), Image.Resampling.NEAREST)
        arr = np.asarray(im, dtype=np.float32) / 255.0
        if self.normalization == "percentile":
            lo, hi = np.percentile(arr, [1, 99])
            if hi > lo + 1e-6:
                arr = np.clip((arr - lo) / (hi - lo), 0.0, 1.0)
            else:
                arr = np.zeros_like(arr)
        # Keep tensors float32 after percentile arithmetic (NumPy may promote to float64).
        arr = np.asarray(arr, dtype=np.float32)
        mask = (np.asarray(ma, dtype=np.float32) > 0).astype(np.float32)
        return torch.from_numpy(arr.copy()).unsqueeze(0), torch.from_numpy(mask.copy()).unsqueeze(0), image_path.name


class DoubleConv(nn.Module):
    def __init__(self, a, b):
        super().__init__()
        self.layers = nn.Sequential(nn.Conv2d(a,b,3,padding=1), nn.BatchNorm2d(b), nn.ReLU(inplace=True),
                                    nn.Conv2d(b,b,3,padding=1), nn.BatchNorm2d(b), nn.ReLU(inplace=True))
    def forward(self, x): return self.layers(x)


class UNet(nn.Module):
    def __init__(self):
        super().__init__()
        self.enc1=DoubleConv(1,16); self.enc2=DoubleConv(16,32); self.enc3=DoubleConv(32,64)
        self.enc4=DoubleConv(64,128); self.pool=nn.MaxPool2d(2); self.middle=DoubleConv(128,256)
        self.up4=DoubleConv(384,128); self.up3=DoubleConv(192,64); self.up2=DoubleConv(96,32)
        self.up1=DoubleConv(48,16); self.final=nn.Conv2d(16,1,1)
    def forward(self,x):
        e1=self.enc1(x); e2=self.enc2(self.pool(e1)); e3=self.enc3(self.pool(e2))
        e4=self.enc4(self.pool(e3)); m=self.middle(self.pool(e4))
        x=F.interpolate(m,size=e4.shape[2:],mode="bilinear",align_corners=False); x=self.up4(torch.cat([x,e4],1))
        x=F.interpolate(x,size=e3.shape[2:],mode="bilinear",align_corners=False); x=self.up3(torch.cat([x,e3],1))
        x=F.interpolate(x,size=e2.shape[2:],mode="bilinear",align_corners=False); x=self.up2(torch.cat([x,e2],1))
        x=F.interpolate(x,size=e1.shape[2:],mode="bilinear",align_corners=False); x=self.up1(torch.cat([x,e1],1))
        return self.final(x)


def loss_fn(logits, targets):
    bce=nn.functional.binary_cross_entropy_with_logits(logits,targets)
    probs=torch.sigmoid(logits); inter=(probs*targets).sum()
    return bce + 1-(2*inter+1e-6)/(probs.sum()+targets.sum()+1e-6)


def per_image_metrics(logits, targets):
    pred=(torch.sigmoid(logits)>0.5).float()
    inter=(pred*targets).sum().item(); pp=pred.sum().item(); tp=targets.sum().item()
    return (2*inter+1e-6)/(pp+tp+1e-6), (inter+1e-6)/(pp+1e-6), (inter+1e-6)/(tp+1e-6)


def evaluate(model, loader, device, csv_path=None):
    model.eval(); rows=[]; loss_total=0.0
    with torch.no_grad():
        for images,masks,names in loader:
            images=images.to(device); masks=masks.to(device); logits=model(images)
            loss_total += loss_fn(logits,masks).item()*images.size(0)
            for i,name in enumerate(names):
                d,p,r=per_image_metrics(logits[i:i+1],masks[i:i+1])
                rows.append({"image":name,"dice":d,"precision":p,"recall":r})
    if csv_path:
        with open(csv_path,"w",newline="",encoding="utf-8") as f:
            w=csv.DictWriter(f,fieldnames=["image","dice","precision","recall"]); w.writeheader(); w.writerows(rows)
    return loss_total/len(loader.dataset), float(np.mean([r["dice"] for r in rows])), rows


def atomic_torch_save(payload, path):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, temp_name = tempfile.mkstemp(prefix=path.name + ".", suffix=".tmp", dir=path.parent)
    os.close(fd)
    try:
        torch.save(payload, temp_name)
        os.replace(temp_name, path)
    finally:
        if os.path.exists(temp_name):
            os.unlink(temp_name)


def run_one(root, out, normalization, epochs, batch_size, patience, seed, resume=False):
    set_seed(seed); device=torch.device("cpu"); torch.set_num_threads(2)
    train=StenosisDataset(root,"train",normalization); val=StenosisDataset(root,"val",normalization)
    test=StenosisDataset(root,"test",normalization)
    train_generator = torch.Generator()
    train_generator.manual_seed(seed)
    train_loader=DataLoader(train,batch_size=batch_size,shuffle=True,num_workers=0,generator=train_generator)
    val_loader=DataLoader(val,batch_size=batch_size,shuffle=False,num_workers=0)
    test_loader=DataLoader(test,batch_size=batch_size,shuffle=False,num_workers=0)
    model=UNet().to(device); opt=torch.optim.Adam(model.parameters(),lr=0.0001)
    best=-1; best_epoch=0; stale=0; history=[]; start_epoch=0; best_model_state=None
    out.mkdir(parents=True,exist_ok=True); checkpoint=out/"best.pth"
    latest_checkpoint=out/"latest_checkpoint.pth"
    if resume and latest_checkpoint.is_file():
        state=torch.load(latest_checkpoint,map_location=device,weights_only=False)
        model.load_state_dict(state["model"])
        opt.load_state_dict(state["optimizer"])
        start_epoch=int(state["epoch"])
        best=float(state["best"]); best_epoch=int(state["best_epoch"])
        stale=int(state["stale"]); history=list(state["history"])
        best_model_state=state["best_model"]
        atomic_torch_save(best_model_state,checkpoint)
        train_generator.set_state(state["train_generator_state"])
        random.setstate(state["python_rng_state"])
        np.random.set_state(state["numpy_rng_state"])
        torch.set_rng_state(state["torch_rng_state"])
        print(f"RESUMED_NORMALIZATION={normalization} FROM_EPOCH={start_epoch}",flush=True)
    elif resume:
        print(f"NO_CHECKPOINT_FOUND_NORMALIZATION={normalization}; starting from epoch 0",flush=True)
    for epoch in range(start_epoch, epochs):
        model.train(); total=0.0
        for images,masks,_ in train_loader:
            opt.zero_grad(); logits=model(images); loss=loss_fn(logits,masks)
            loss.backward(); opt.step(); total+=loss.item()
        val_loss,val_dice,_=evaluate(model,val_loader,device)
        history.append({"epoch":epoch+1,"train_loss":total/len(train_loader),"val_loss":val_loss,"val_dice":val_dice})
        print(f"NORMALIZATION={normalization} EPOCH={epoch+1} VAL_DICE={val_dice:.6f}",flush=True)
        if val_dice>best:
            best=val_dice; best_epoch=epoch+1; stale=0
            best_model_state=copy.deepcopy(model.state_dict())
            atomic_torch_save(best_model_state,checkpoint)
        else:
            stale+=1
        # Save a complete, atomically replaced checkpoint after every completed epoch.
        atomic_torch_save({
            "model": model.state_dict(), "best_model": best_model_state, "optimizer": opt.state_dict(),
            "epoch": epoch + 1, "best": best, "best_epoch": best_epoch,
            "stale": stale, "history": history,
            "train_generator_state": train_generator.get_state(),
            "python_rng_state": random.getstate(), "numpy_rng_state": np.random.get_state(),
            "torch_rng_state": torch.get_rng_state(), "seed": seed,
            "normalization": normalization
        }, latest_checkpoint)
        if stale>=patience:
            break
    if not checkpoint.is_file():
        raise RuntimeError(f"No best checkpoint was produced for {normalization}")
    model.load_state_dict(best_model_state)
    test_loss,test_dice,rows=evaluate(model,test_loader,device,out/"test_metrics.csv")
    metrics={"normalization":normalization,"seed":seed,"epochs_completed":len(history),"best_epoch":best_epoch,
             "best_validation_dice":best,"test_loss":test_loss,"test_dice":test_dice,
             "test_precision_mean":float(np.mean([r["precision"] for r in rows])),
             "test_recall_mean":float(np.mean([r["recall"] for r in rows])),"history":history}
    (out/"metrics.json").write_text(json.dumps(metrics,indent=2),encoding="utf-8")
    print("EXPERIMENT_RESULT="+json.dumps(metrics),flush=True)
    return metrics


def main():
    p=argparse.ArgumentParser()
    p.add_argument("--data",default="data/stenosis_binary_dataset"); p.add_argument("--output",default="outputs/normalization")
    p.add_argument("--epochs",type=int,default=10); p.add_argument("--batch-size",type=int,default=2)
    p.add_argument("--patience",type=int,default=4); p.add_argument("--seed",type=int,default=20261205)
    p.add_argument("--only",choices=["all","baseline","percentile"],default="all",
                   help="Train only one normalization variant to avoid repeating completed work.")
    p.add_argument("--resume",action="store_true",help="Resume the selected variant from its latest completed-epoch checkpoint.")
    a=p.parse_args(); root=Path(a.data); out=Path(a.output)
    out.mkdir(parents=True,exist_ok=True)
    baseline_path=out/"baseline"/"metrics.json"
    percentile_path=out/"percentile"/"metrics.json"

    if a.only in ("all","baseline"):
        baseline=run_one(root,out/"baseline","none",a.epochs,a.batch_size,a.patience,a.seed,a.resume)
    elif baseline_path.is_file():
        baseline=json.loads(baseline_path.read_text(encoding="utf-8"))
    else:
        raise SystemExit("BASELINE_METRICS_MISSING: provide the completed baseline metrics before --only percentile")

    if a.only in ("all","percentile"):
        percentile=run_one(root,out/"percentile","percentile",a.epochs,a.batch_size,a.patience,a.seed,a.resume)
    elif percentile_path.is_file():
        percentile=json.loads(percentile_path.read_text(encoding="utf-8"))
    else:
        raise SystemExit("PERCENTILE_METRICS_MISSING")

    summary={"seed":a.seed,"same_split":True,"same_architecture":True,"same_training_parameters":True,
             "baseline":baseline,"percentile":percentile,
             "validation_dice_change":percentile["best_validation_dice"]-baseline["best_validation_dice"],
             "test_dice_change":percentile["test_dice"]-baseline["test_dice"]}
    (out/"normalization_comparison.json").write_text(json.dumps(summary,indent=2),encoding="utf-8")
    with open(out/"normalization_comparison.csv","w",newline="",encoding="utf-8") as f:
        w=csv.writer(f); w.writerow(["variant","best_validation_dice","test_dice","test_precision_mean","test_recall_mean","best_epoch"])
        for name,m in [("baseline",baseline),("percentile",percentile)]:
            w.writerow([name,m["best_validation_dice"],m["test_dice"],m["test_precision_mean"],m["test_recall_mean"],m["best_epoch"]])
    print("NORMALIZATION_EXPERIMENT_COMPLETED",flush=True)


if __name__=="__main__": main()
