import os
import io
import base64
import numpy as np
from PIL import Image, ImageOps
import cv2
from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel
from typing import List, Optional

app = FastAPI(
    title="GAMS Face Recognition Microservice",
    description="SFace & YuNet deep learning face recognition microservice.",
    version="2.1.0",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

DIR_PATH = os.path.dirname(os.path.abspath(__file__))
YUNET_PATH = os.path.join(DIR_PATH, "face_detection_yunet_2023mar.onnx")
SFACE_PATH = os.path.join(DIR_PATH, "face_recognition_sface_2021dec.onnx")

yunet_detector = None
sface_recognizer = None

if os.path.exists(YUNET_PATH) and os.path.exists(SFACE_PATH):
    try:
        # 0.60 confidence threshold tolerates varied classroom lighting without false positives
        yunet_detector = cv2.FaceDetectorYN.create(YUNET_PATH, "", (320, 320), 0.60, 0.3, 5000)
        sface_recognizer = cv2.FaceRecognizerSF.create(SFACE_PATH, "")
        print("[SFace] Deep Learning YuNet & SFace models loaded successfully!")
    except Exception as e:
        print("[SFace] Error initializing SFace models:", e)


class ExtractRequest(BaseModel):
    imageBase64: str


class CompareRequest(BaseModel):
    enrolledEmbedding: List[float]
    imageBufferBase64: str
    threshold: Optional[float] = 0.363


def decode_image_base64(base64_str: str) -> tuple[np.ndarray, Image.Image]:
    try:
        if "," in base64_str:
            base64_str = base64_str.split(",")[1]
        img_bytes = base64.b64decode(base64_str)
        img = ImageOps.exif_transpose(Image.open(io.BytesIO(img_bytes))).convert("RGB")
        return cv2.cvtColor(np.array(img), cv2.COLOR_RGB2BGR), img
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"Invalid image encoding: {str(e)}")


def make_thumbnail_base64(pil_img: Image.Image, max_size: int = 400) -> str:
    thumb = pil_img.copy()
    thumb.thumbnail((max_size, max_size))
    buf = io.BytesIO()
    thumb.save(buf, format="JPEG", quality=80)
    return base64.b64encode(buf.getvalue()).decode("ascii")


def extract_sface_embedding(bgr_image: np.ndarray) -> Optional[List[float]]:
    """
    Detects the most prominent face using YuNet and returns a L2-normalized 128-dim SFace embedding.
    Returns None if no face is detected or models are unavailable (never mixes incompatible fallback features).
    """
    if yunet_detector is None or sface_recognizer is None:
        return None

    h, w, _ = bgr_image.shape
    if h == 0 or w == 0:
        return None

    yunet_detector.setInputSize((w, h))
    _, faces = yunet_detector.detect(bgr_image)
    if faces is None or len(faces) == 0:
        return None

    best_face = max(faces, key=lambda f: f[-1])
    aligned = sface_recognizer.alignCrop(bgr_image, best_face)
    feature = sface_recognizer.feature(aligned)
    vec = feature.flatten()
    norm = np.linalg.norm(vec)
    if norm > 0:
        vec = vec / norm
    return vec.tolist()


def compute_cosine_similarity(vec1: List[float], vec2: List[float]) -> float:
    a = np.array(vec1, dtype=np.float32)
    b = np.array(vec2, dtype=np.float32)

    if len(a) == 0 or len(b) == 0 or len(a) != len(b):
        return 0.0

    norm_a = np.linalg.norm(a)
    norm_b = np.linalg.norm(b)
    if norm_a == 0 or norm_b == 0:
        return 0.0

    return float(np.dot(a, b) / (norm_a * norm_b))


@app.get("/health")
def health_check():
    return {
        "status": "healthy",
        "service": "GAMS Face Recognition Microservice (SFace + YuNet)",
        "sface_active": sface_recognizer is not None,
    }


@app.post("/extract-embedding")
def extract_embedding(payload: ExtractRequest):
    if not payload.imageBase64:
        raise HTTPException(status_code=400, detail="imageBase64 is required")

    cv_img, pil_img = decode_image_base64(payload.imageBase64)
    emb = extract_sface_embedding(cv_img)
    if emb is None:
        raise HTTPException(status_code=422, detail="No clear face detected in the image")

    return {
        "success": True,
        "faceDetected": True,
        "embedding": emb,
        "dimension": len(emb),
        "thumbnailBase64": make_thumbnail_base64(pil_img),
    }


@app.post("/compare-face")
def compare_face(payload: CompareRequest):
    threshold = payload.threshold if payload.threshold is not None else 0.363
    cv_img, _ = decode_image_base64(payload.imageBufferBase64)
    selfie_embedding = extract_sface_embedding(cv_img)

    if selfie_embedding is None:
        return {
            "success": True,
            "faceDetected": False,
            "similarity": 0.0,
            "isMatch": False,
            "threshold": threshold,
            "detail": "No face detected in selfie",
        }

    similarity = compute_cosine_similarity(payload.enrolledEmbedding, selfie_embedding)
    is_match = similarity >= threshold

    return {
        "success": True,
        "faceDetected": True,
        "similarity": round(similarity, 4),
        "isMatch": is_match,
        "threshold": threshold,
    }


if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host="0.0.0.0", port=8000)
