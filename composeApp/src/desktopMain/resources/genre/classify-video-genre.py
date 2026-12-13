"""Suggest FrameFlow genres from video frames using a local TinyCLIP or SigLIP checkpoint."""

import argparse
import io
import json
import math
import os
from pathlib import Path
import re
from statistics import median
import subprocess


GENRES = {
    "LIVE_ACTION": "live-action footage of real people or a real-world scene",
    "GAMING": "video game gameplay with a rendered scene or game interface",
    "EDUCATION": "an instructional lesson with a presenter, whiteboard, or tutorial demonstration",
    "TRAVEL": "travel footage showing a city, landmark, scenic landscape, or sightseeing",
    "MOVIE": "a cinematic scene from a fictional movie with actors on a film set",
    "ANIMATION": "an animated cartoon or anime scene with illustrated characters",
    "DRAMA": "a scripted television drama scene with actors in conversation",
    "MUSIC": "a musical performance with singers, musicians, instruments, or a concert stage",
    "SPORTS": "athletes playing a sport in a stadium, court, field, or arena",
    "FAMILY": "candid home-video footage of family members together",
    "DOCUMENTARY": "a nonfiction documentary scene showing wildlife, history, or scientific fieldwork",
    "OTHER": "unidentified or generic footage with no clear subject",
}

FRAMEFLOW_LOOPBACK = re.compile(r"http://127\.0\.0\.1:[0-9]{1,5}/media/[0-9a-f]{32}\Z")
# Limit decoding to standalone media demuxers. Playlist and manifest readers can
# follow additional paths or URLs.
MEDIA_FORMATS = "mov,matroska,avi,asf,mpeg,mpegts,flv,rm,ogg"
# Avoid suggesting a genre merely because it scored above all the other weak matches.
MINIMUM_SUGGESTION_SCORE = 0.05
TINYCLIP_MINIMUM_SUGGESTION_SCORE = 0.50
TINYCLIP_GAMING_COMPARISON = (
    "This is a photo of a scene from actual video game gameplay with characters, vehicles, or objects in a game world.",
    "This is a photo of a computer calibration or diagnostic screen with a crosshair, measurement graphics, and status bars.",
)


def run_media_tool(executable, arguments):
    return subprocess.run(
        [executable, "-v", "error", *arguments],
        stdin=subprocess.DEVNULL,
        stdout=subprocess.PIPE,
        stderr=subprocess.DEVNULL,
        timeout=60,
        check=True,
    ).stdout


def sample_frames(video, loopback=False):
    protocols = "http,tcp,pipe" if loopback else "file,pipe"
    input_options = ["-protocol_whitelist", protocols, "-format_whitelist", MEDIA_FORMATS]
    metadata = run_media_tool("ffprobe", [
        *input_options, "-show_entries", "format=duration",
        "-of", "default=noprint_wrappers=1:nokey=1", "-i", str(video),
    ])
    try:
        duration = float(metadata)
    except ValueError:
        raise ValueError("The video duration is unavailable.") from None
    if not math.isfinite(duration) or duration <= 0:
        raise ValueError("The video duration is unavailable.")

    frames = []
    for fraction in (0.1, 0.23, 0.37, 0.5, 0.63, 0.77, 0.9):
        try:
            image = run_media_tool("ffmpeg", [
                "-nostdin", *input_options, "-ss", f"{duration * fraction:.6f}",
                "-i", str(video), "-map", "0:V:0", "-frames:v", "1",
                "-vf", "scale=224:224:force_original_aspect_ratio=decrease",
                "-f", "image2pipe", "-c:v", "mjpeg", "pipe:1",
            ])
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            continue
        if image:
            frames.append(image)
    if len(frames) < 3:
        raise ValueError("Fewer than three sampled video frames could be decoded.")
    return frames


def classify_frames(model_path, frames, model_kind):
    os.environ["HF_HUB_OFFLINE"] = "1"
    os.environ["TRANSFORMERS_OFFLINE"] = "1"
    os.environ["HF_HUB_DISABLE_TELEMETRY"] = "1"
    import torch
    from PIL import Image
    from transformers import AutoModel, AutoProcessor, CLIPModel, CLIPProcessor

    tinyclip = model_kind == "tinyclip"
    processor_class = CLIPProcessor if tinyclip else AutoProcessor
    model_class = CLIPModel if tinyclip else AutoModel
    processor = processor_class.from_pretrained(model_path, local_files_only=True, trust_remote_code=False)
    model = model_class.from_pretrained(
        model_path, local_files_only=True, use_safetensors=True, **({} if tinyclip else {"trust_remote_code": False}),
    ).eval()
    images = [Image.open(io.BytesIO(frame)).convert("RGB") for frame in frames]
    prompts = [f"This is a photo of {description}." for description in GENRES.values()]
    inputs = processor(text=prompts, images=images, padding=True if tinyclip else "max_length", return_tensors="pt")
    with torch.inference_mode():
        logits = model(**inputs).logits_per_image
        scores = (logits.softmax(dim=1) if tinyclip else logits.sigmoid()).tolist()
        minimum_score = TINYCLIP_MINIMUM_SUGGESTION_SCORE if tinyclip else MINIMUM_SUGGESTION_SCORE
        result = summarize(scores, minimum_score)
        if tinyclip and result["suggestedGenre"] == "GAMING":
            comparison = processor(
                text=list(TINYCLIP_GAMING_COMPARISON), images=images, padding=True, return_tensors="pt",
            )
            comparison_logits = model(**comparison).logits_per_image.tolist()
            if has_diagnostic_majority(comparison_logits):
                result["suggestedGenre"] = None
        return result


def has_diagnostic_majority(comparison_logits):
    diagnostic_wins = sum(diagnostic > gameplay for gameplay, diagnostic in comparison_logits)
    return diagnostic_wins > len(comparison_logits) / 2


def summarize(scores, minimum_score=MINIMUM_SUGGESTION_SCORE):
    winners = [max(range(len(GENRES)), key=frame.__getitem__) for frame in scores]
    candidates = sorted(
        (
            {"genre": genre, "medianScore": round(median(frame[index] for frame in scores), 6),
             "sampleWins": winners.count(index)}
            for index, genre in enumerate(GENRES)
        ),
        key=lambda result: result["medianScore"],
        reverse=True,
    )
    first = candidates[0]
    suggest = (
        first["genre"] != "OTHER"
        and first["medianScore"] >= minimum_score
        and first["sampleWins"] > len(scores) / 2
    )
    suggestion = first["genre"] if suggest else None
    return {"frames": len(scores), "suggestedGenre": suggestion, "rankedGenres": candidates}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", help="Video file accessible to the operating system")
    parser.add_argument("--frameflow-loopback", action="store_true", help=argparse.SUPPRESS)
    parser.add_argument("--model", type=Path, required=True, help="Local FrameFlow TinyCLIP or SigLIP directory")
    parser.add_argument("--model-kind", choices=("tinyclip", "siglip"), help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.frameflow_loopback:
        if not FRAMEFLOW_LOOPBACK.fullmatch(args.video):
            parser.error("Invalid FrameFlow loopback address.")
        os.environ.pop("http_proxy", None)
        os.environ.pop("HTTP_PROXY", None)
        source = args.video
    else:
        source = Path(args.video)
        if not source.is_file():
            parser.error("The video must be a readable file.")
        source = source.resolve()
    if not (args.model / "model.safetensors").is_file():
        parser.error("The local model.safetensors file is missing.")
    try:
        model_type = json.loads((args.model / "config.json").read_text(encoding="utf-8")).get("model_type")
    except (OSError, ValueError):
        parser.error("The local model configuration is unreadable.")
    model_kind = {"clip": "tinyclip", "siglip": "siglip"}.get(model_type)
    if model_kind is None or (args.model_kind is not None and args.model_kind != model_kind):
        parser.error("The local model configuration does not match the requested model.")

    try:
        frames = sample_frames(source, loopback=args.frameflow_loopback)
    except (OSError, subprocess.SubprocessError):
        parser.exit(1, "Video decoding failed. Check that FFmpeg, FFprobe, and the file are accessible.\n")
    except ValueError as error:
        parser.exit(1, f"{error}\n")

    try:
        result = classify_frames(args.model.resolve(), frames, model_kind)
    except (ImportError, OSError, RuntimeError, ValueError):
        parser.exit(1, "Local inference failed. Check the model files and Python dependencies.\n")
    print(json.dumps(result, indent=2, allow_nan=False))


if __name__ == "__main__":
    main()
