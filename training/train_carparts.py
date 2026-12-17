"""Train a compact automotive exterior-parts segmentation baseline."""
from pathlib import Path
from ultralytics import YOLO

ROOT = Path(__file__).resolve().parent
RUNS = ROOT / "runs"

def main():
    # Ultralytics downloads the public Carparts-Seg dataset on first run.
    model = YOLO("yolo26n-seg.pt")
    model.train(
        data="carparts-seg.yaml",
        epochs=100,
        imgsz=640,
        batch=8,
        device="0",  # change to "cpu" if no CUDA GPU (will be much slower)
        project=str(RUNS),
        name="carparts_yolo26n_seg",
        patience=20,
        workers=4,
    )
    best = RUNS / "carparts_yolo26n_seg" / "weights" / "best.pt"
    trained = YOLO(str(best))
    trained.val(data="carparts-seg.yaml", imgsz=640)
    trained.export(format="tflite", imgsz=320, int8=True)

if __name__ == "__main__":
    main()
