"""Offline, aggregate-only verification benchmark. No database or network."""
import argparse
import hashlib
import io
import json
import re
import sys
from pathlib import Path

import cv2

if __package__:
    from . import auth_face as auth
else:
    import auth_face as auth


def read_unique(path, seen):
    if path.is_symlink() or not path.is_file() or not 0 < path.stat().st_size <= 5242880:
        raise ValueError("Invalid or oversized JPEG.")
    data = path.read_bytes()
    return unique_image(data, seen)


def unique_image(data, seen):
    digest = hashlib.sha256(data).digest()
    if digest in seen:
        raise ValueError("Duplicate JPEG across enrollments or probes.")
    seen.add(digest)
    image = auth.read_capture(io.BytesIO(data))
    if image is None:
        raise ValueError("Unreadable JPEG.")
    return data, image


def score_trial(owner, references, vectors):
    accepted = {key for key, ref in references.items() if vectors and all(
        auth.cosine_similarity(ref, v) > auth.MATCH_THRESHOLD for v in vectors)}
    return int(owner not in accepted), len(accepted - {owner})


def evaluate(root, live=False):
    enrolled = root / "enrolled"
    probes = root / "probes"
    if not enrolled.is_dir() or not probes.is_dir() or enrolled.is_symlink() or probes.is_symlink():
        raise ValueError("Expected enrolled/ and probes/ directories.")
    seen = set()
    references = {}
    for path in [*enrolled.glob("*.face"), *enrolled.glob("*.jpg")]:
        if path.stem in references:
            raise ValueError("Duplicate enrollment for one subject.")
        if not auth.is_valid_employee_id(path.stem):
            raise ValueError("Invalid subject code.")
        if path.suffix == ".face":
            _, image = unique_image(auth.face_store.decrypt(path), seen)
        else:
            _, image = read_unique(path, seen)
        references[path.stem] = auth.load_face_vector(image)
    if len(references) < 2 or {p.name for p in probes.iterdir() if p.is_dir()} != set(references):
        raise ValueError("Need matching probe folders for at least two distinct people.")
    detector = auth.load_face_detector()
    trials = rejected = false_accepts = failed_checks = 0
    for owner in references:
        folder = probes / owner
        paths = list(folder.glob("*" if live else "*.jpg"))
        if folder.is_symlink() or not paths:
            raise ValueError("Missing independent probes.")
        for path in paths:
            vectors = []
            if live:
                if __package__:
                    from . import liveness
                else:
                    import liveness
                poses = path.name.split("_")[-1]
                if (path.is_symlink() or not path.is_dir() or not re.fullmatch("N([EMS]N){4}", poses)
                        or len(list(path.glob("*.jpg"))) != 9):
                    raise ValueError("Expected session_POSES/ with 1.jpg through 9.jpg.")
                packet = io.BytesIO()
                for index in range(1, 10):
                    data, _ = read_unique(path / f"{index}.jpg", seen)
                    packet.write(len(data).to_bytes(4, "big"))
                    packet.write(data)
                    if packet.tell() > 5242880:
                        raise ValueError("Sequence exceeds client size limit.")
                packet.seek(0)

                def collect(frame, landmarks):
                    vector = auth.candidate_vector(detector, frame, landmarks)
                    if vector is None:
                        return False
                    vectors.append(vector)
                    return True

                if not liveness.verify(packet, poses, auth.read_capture, collect):
                    vectors.clear()
            else:
                vector = auth.candidate_vector(detector, read_unique(path, seen)[1])
                if vector is not None:
                    vectors.append(vector)
            failed_checks += int(not vectors)
            miss, wrong = score_trial(owner, references, vectors)
            rejected += miss
            false_accepts += wrong
            trials += 1
    impostors = trials * (len(references) - 1)
    return dict(mode="sequence" if live else "single", threshold=auth.MATCH_THRESHOLD,
                subjects=len(references), genuine_trials=trials, false_rejections=rejected,
                FRR=rejected / trials, impostor_trials=impostors, false_acceptances=false_accepts,
                FAR=false_accepts / impostors, failed_before_comparison=failed_checks)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("root", type=Path)
    parser.add_argument("--live", action="store_true")
    args = parser.parse_args()
    try:
        print(json.dumps(evaluate(args.root, args.live), indent=2))
    except (OSError, ValueError, RuntimeError, cv2.error) as exc:
        print(str(exc) if type(exc) is ValueError else "Evaluation failed. Check data and model.", file=sys.stderr)
        sys.exit(2)
