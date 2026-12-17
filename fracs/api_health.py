"""Isolated registration readiness probes. No employee data in results."""
import asyncio
import json
import os
from pathlib import Path
import re
import secrets
import sys
import time

INSTANCE = secrets.token_hex(8)
snapshot = {"db": "WAIT", "ai": "WAIT"}
updated = time.monotonic()


def check_db():
    import registry
    registry.enrollment_access.require_admin()
    if len(registry.private_file(os.environ["FACE_REGISTRY_KEY_FILE"], 32)) != 32:
        raise ValueError()
    accounts = json.loads(registry.private_file(os.environ["REG_API_ACCOUNTS"], 262144))
    if not accounts:
        raise ValueError()
    for digest, account in accounts.items():
        if (not re.fullmatch("[0-9a-f]{64}", digest) or len(account) != 2
                or not re.fullmatch("api_[A-Za-z0-9_]{1,28}", account[0]) or not account[1]):
            raise ValueError()
        with registry.connect(account) as db, db.cursor() as cur:
            cur.execute("""SELECT branch FROM face_registrar
                WHERE login_name=SUBSTRING_INDEX(USER(),'@',1) AND enabled=1""")
            if not cur.fetchone():
                raise ValueError()
            cur.execute("SELECT emp_id,encrypted_vector,encrypted_photo FROM face_registry LIMIT 0")
            cur.execute("SELECT enrollment_id FROM face_review_history LIMIT 0")
            cur.execute("SELECT enrollment_id FROM face_enrollment_history LIMIT 0")
            cur.execute("""SELECT e.emp_id,e.name,e.department,a.employment_status
                FROM employinfo e JOIN employee_access a ON a.emp_id=e.emp_id LIMIT 0""")


def check_ai():
    import identity
    import liveness
    import numpy as np
    identity.self_test()
    with liveness.open_model() as model:
        model.detect(liveness.mp.Image(image_format=liveness.mp.ImageFormat.SRGB,
                                      data=np.zeros((160,160,3), dtype=np.uint8)))


async def probe(name):
    proc = await asyncio.create_subprocess_exec(
        sys.executable, str(Path(__file__).resolve()), name,
        stdout=asyncio.subprocess.DEVNULL, stderr=asyncio.subprocess.DEVNULL)
    try:
        return "OK" if await asyncio.wait_for(proc.wait(), 40) == 0 else "FAIL"
    except asyncio.TimeoutError:
        return "FAIL"
    finally:
        if proc.returncode is None:
            try:
                proc.kill()
            except ProcessLookupError:
                pass
            await proc.wait()


async def refresh():
    global snapshot, updated
    while True:
        results = await asyncio.gather(probe("db"), probe("ai"), return_exceptions=True)
        snapshot = {name: value if isinstance(value, str) else "FAIL"
                    for name, value in zip(("db", "ai"), results)}
        updated = time.monotonic()
        await asyncio.sleep(60)


def report():
    age = int(time.monotonic() - updated)
    values = snapshot if age <= 120 else {"db":"STALE", "ai":"STALE"}
    return dict(values, age=age, instance=INSTANCE)


if __name__ == "__main__":
    try:
        {"ai":check_ai, "db":check_db}[sys.argv[1]]()
    except Exception:
        sys.exit(1)
