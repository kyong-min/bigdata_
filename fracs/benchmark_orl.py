"""Offline ORL benchmark. Credit: Olivetti Research Laboratory, Cambridge."""
import argparse
import json
import zipfile

import cv2
import numpy as np
if __package__:
    from . import auth_face, face_common, identity, legacy_pixels
else:
    import auth_face, face_common, identity, legacy_pixels


def measure(refs, probes, threshold):
    genuine = wrong = misses = comparisons = 0
    for owner, vector in probes:
        if vector is None:
            misses += 1
            continue
        for key, ref in refs.items():
            if ref is None:
                continue
            comparisons += 1
            if auth_face.cosine_similarity(ref, vector) > threshold:
                if key == owner:
                    genuine += 1
                else:
                    wrong += 1
    n = len(probes)
    return dict(threshold=threshold, enrollment_failures=sum(r is None for r in refs.values()),
                detection_failures=misses, comparisons=comparisons, genuine=n, rejected=n-genuine,
                impostors=n*(len(refs)-1), false_accepts=wrong)


def benchmark(archive):
    haar = face_common.load_face_detector()
    old, new = {}, {}
    pixels, detected, features = [], [], []
    with zipfile.ZipFile(archive) as data:
        for person in range(1, 41):
            for i in range(1, 11):
                raw = data.read(f"s{person}/{i}.pgm")
                image = cv2.imdecode(np.frombuffer(raw, np.uint8), cv2.IMREAD_COLOR)
                if i == 1:
                    image = cv2.resize(image, face_common.FACE_SIZE)
                encoded = cv2.imencode(".jpg", image)[1]
                image = cv2.imdecode(encoded, cv2.IMREAD_COLOR)
                if i == 1:
                    old[person] = legacy_pixels.load_face_vector(image)
                    new[person] = identity.feature(image)
                else:
                    pixels.append((person, legacy_pixels.load_face_vector(image)))
                    detected.append((person, legacy_pixels.candidate_vector(haar, image)))
                    features.append((person, identity.feature(image)))
    return {"old_haar": measure(old, detected, .75), "old_precropped": measure(old, pixels, .75),
            "yunet_sface": measure(new, features, identity.THRESHOLD)}


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("archive")
    print(json.dumps(benchmark(parser.parse_args().archive), indent=2))
