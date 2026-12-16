"""ORL (Olivetti Research Laboratory): closed and leave-one-identity-out gallery tests."""
import argparse
import json
import zipfile

import cv2
import numpy as np
if __package__:
    from . import duplicates, identity
else:
    import duplicates, identity


def benchmark(path):
    def sample(person, index):
        data = archive.read(f"s{person}/{index}.pgm")
        frame = cv2.imdecode(np.frombuffer(data, np.uint8), cv2.IMREAD_COLOR)
        jpeg = cv2.imencode(".jpg", cv2.resize(frame, (200, 200)))[1]
        return identity.reference(cv2.imdecode(jpeg, cv2.IMREAD_COLOR))

    with zipfile.ZipFile(path) as archive:
        gallery = [(i, sample(i, 1)) for i in range(1, 41)]
        blocked = review = wrong_block = wrong_review = first = 0
        for person, _ in gallery:
            for index in range(2, 11):
                hits = duplicates.compare(sample(person, index), gallery)
                first += int(bool(hits) and hits[0].employee == person)
                own = next((h for h in hits if h.employee == person), None)
                other = next((h for h in hits if h.employee != person), None)
                if own is not None:
                    blocked += int(own.score >= identity.THRESHOLD)
                    review += int(own.score < identity.THRESHOLD)
                if other is not None:
                    wrong_block += int(other.score >= identity.THRESHOLD)
                    wrong_review += int(other.score < identity.THRESHOLD)
    return dict(subjects=len(gallery), probes=360, blocked=blocked, review=review,
                missed=360-blocked-review, top_candidate_correct=first,
                absent_identity_blocked=wrong_block, absent_identity_review=wrong_review)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("archive")
    print(json.dumps(benchmark(parser.parse_args().archive), indent=2))
