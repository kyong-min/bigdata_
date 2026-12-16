"""Offline public-data proxy tests. Never reads the production dataset or database."""
import io
import json
from pathlib import Path
import time
import zipfile
import cv2
import numpy as np
from PIL import Image
import auth_face
import identity
import liveness

ROOT = Path("output/pilot")


def jpeg(image):
    ok, buffer = cv2.imencode(".jpg", image)
    if not ok:
        raise ValueError("JPEG encode failed")
    return buffer.tobytes()


def decode(data):
    return auth_face.read_capture(io.BytesIO(data))


def yale():
    people = []
    with zipfile.ZipFile(ROOT / "yale.zip") as archive:
        for i in range(1, 16):
            images = {}
            for label in "normal glasses noglasses leftlight rightlight centerlight happy sleepy surprised sad wink".split():
                name = f"Face_Recognition-HEAD/data/yalefaces/yalefaces/subject{i:02d}.{label}"
                if name not in archive.namelist():
                    continue
                with Image.open(io.BytesIO(archive.read(name))) as image:
                    images[label] = np.asarray(image.convert("RGB"))[:, :, ::-1].copy()
            people.append(images)
    return people


def assess(people):
    refs = [identity.feature(decode(jpeg(p["normal"]))) for p in people]
    result = {"failed_enrollments": sum(x is None for x in refs)}
    for label in "glasses noglasses centerlight leftlight rightlight happy sleepy surprised sad wink dark bright".split():
        total = correct = missed = wrong = other = duplicates = 0
        for i, person in enumerate(people):
            if label in ("dark", "bright"):
                img = cv2.convertScaleAbs(person["sad"], alpha=.22 if label=="dark" else 1.65)
            elif label in person:
                img = person[label]
            else:
                continue
            if np.array_equal(person["sad"] if label in ("dark", "bright") else img, person["normal"]):
                duplicates += 1
                continue
            vector = identity.feature(decode(jpeg(img)))
            total += 1
            missed += vector is None
            for j, ref in enumerate(refs):
                other += int(i != j)
                if ref is not None and vector is not None and auth_face.cosine_similarity(ref, vector) > identity.THRESHOLD:
                    if i == j:
                        correct += 1
                    else:
                        wrong += 1
        result[label] = dict(accepted=correct, genuine_trials=total, detection_failures=missed,
                             false_accepts=wrong, impostor_trials=other, duplicates_excluded=duplicates)
    return result


def packet(frames):
    return b"".join(len(f).to_bytes(4, "big")+f for f in frames)


def evaluate_sequence(ref, frames, poses):
    def matches(image, landmarks):
        v = identity.feature(image, landmarks)
        return v is not None and auth_face.cosine_similarity(ref, v) > identity.THRESHOLD
    return liveness.verify(io.BytesIO(packet(frames)), poses, auth_face.read_capture, matches)


def sequence_tests(people):
    from itertools import product
    sequence = "NENMNSNEN"
    photo = expression = all_identity = 0
    times = []
    unique_pass = unique_total = 0
    for person in people:
        ref = identity.reference(decode(jpeg(person["normal"])))
        photo += evaluate_sequence(ref,[jpeg(person["happy"])]*9,sequence)
        # Fixed expression proxies; not recordings of live users following instructions.
        labels = ["noglasses","sleepy","sad","surprised","leftlight","happy",
                  "rightlight","sleepy","glasses"]
        frames = [jpeg(person[k]) for k in labels]
        frames[7] = jpeg(cv2.convertScaleAbs(person["sleepy"],alpha=.95))
        expression += evaluate_sequence(ref,frames,sequence)
        if "centerlight" in person:
            alternative = [jpeg(person[k]) for k in ("centerlight","sleepy","sad","surprised",
                                                      "leftlight","happy","rightlight","wink","glasses")]
            if len(set(alternative)) == 9:
                unique_total += 1
                unique_pass += evaluate_sequence(ref,alternative,sequence)
        # Force all nine detector, landmark and embedding calls even on early rejection.
        start = time.perf_counter()
        valid = True
        with liveness.open_model() as model:
            for encoded in frames:
                frame = decode(encoded)
                rgb = cv2.cvtColor(frame,cv2.COLOR_BGR2RGB)
                model.detect(liveness.mp.Image(image_format=liveness.mp.ImageFormat.SRGB,data=rgb))
                vector = identity.feature(frame)
                valid &= vector is not None and auth_face.cosine_similarity(ref,vector)>identity.THRESHOLD
        times.append((time.perf_counter()-start)*1000)
        all_identity += int(valid)
    clip = cv2.VideoCapture(str(ROOT/"avatar.mp4"))
    video = []
    try:
        while True:
            ok, frame = clip.read()
            if not ok:
                break
            video.append(jpeg(frame))
    finally:
        clip.release()
    if len(video) < 10:
        raise ValueError("Missing synthetic video frames")
    ref = identity.reference(decode(video[0]))
    frames = [video[i] for i in np.linspace(1,len(video)-1,9,dtype=int)]
    replay_matches = sum(evaluate_sequence(ref,frames,"N"+"N".join(order)+"N")
                         for order in product("EMS",repeat=4))
    return dict(distinct_accepted=unique_pass, distinct_trials=unique_total, still_accepted=photo, still_trials=len(people), expressions_accepted=expression,
                sequences=len(people), nine_identity_pass=all_identity, replay_accepted=replay_matches,
                replay_orders=81, unique_clips=1, nine_processing_ms_p50_p95=np.percentile(times,[50,95]).tolist())


if __name__ == "__main__":
    people = yale()
    print(json.dumps(dict(conditions=assess(people),
                          sequences=sequence_tests(people)),indent=2))
