"""Train a compact exterior-parts segmentation baseline.

This public baseline covers exterior body parts only. It is not a KAMAZ/Priora
mechanical-parts model. Keep the limits visible in the app until a model has
been integrated and validated on real vehicle footage.
"""
import os
from pathlib import Path
from ultralytics import YOLO

ROOT = Path(__file__).resolve().parent
RUNS = ROOT / "runs"

def main():
    epochs = int(os.getenv("AI_MECHANIC_EPOCHS", "30"))
    model = YOLO("yolo26n-seg.pt")
    model.train(
        data="carparts-seg.yaml",
        epochs=epochs,
        imgsz=640,
        batch=4,
        device="cpu",
        project=str(RUNS),
        name="carparts_yolo26n_seg",
        patience=8,
        workers=2,
        cache=False,
    )
    best = RUNS / "carparts_yolo26n_seg" / "weights" / "best.pt"
    trained = YOLO(str(best))
    metrics = trained.val(data="carparts-seg.yaml", imgsz=640, device="cpu")
    print("Validation metrics:", metrics.results_dict)
    trained.export(format="tflite", imgsz=320, int8=True)

if __name__ == "__main__":
    main()
