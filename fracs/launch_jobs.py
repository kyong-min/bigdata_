"""Generate (never install) system LaunchDaemons for the API and its observer."""
import json
import os
from pathlib import Path
import plistlib
import re
import sys

COMMON = {"REG_API_CA","REG_API_CERT","REG_API_KEY","REG_STATUS_TOKEN_FILE"}
API = {"REG_API_ACCOUNTS","FACE_REGISTRY_HOST","FACE_REGISTRY_KEY_FILE"}
MONITOR = {"REG_API_HOST","REG_MONITOR_DIR"}


def jobs(config):
    if config["api"]["user"] == config["monitor"]["user"]:
        raise ValueError("API and monitor require different service users")
    root = Path(__file__).resolve().parent
    for role, script, required, optional in [
        ("api", "registration_api.py", API,
         {"REG_API_BIND","FACE_REGISTRY_PORT","FACE_REGISTRY_DB","FACE_REGISTRY_CA","MPLCONFIGDIR"}),
        ("monitor", "api_monitor.py", MONITOR, {"REG_ALERT_URL_FILE"})]:
        entry = config[role]
        user, env = entry["user"], entry["env"]
        if (not re.fullmatch("[a-z_][a-z0-9_-]*",user) or user == "root"
                or not (COMMON | required) <= env.keys()
                or env.keys() - COMMON - required - optional - {"REG_API_PORT"}
                or not all(isinstance(v,str) and v.strip() for v in env.values())):
            raise ValueError("Invalid service user or environment for " + role)
        for k,v in env.items():
            if k.endswith(("_FILE","_CA","_CERT","_KEY","_DIR","_ACCOUNTS","CONFIGDIR")):
                if not Path(v).is_absolute():
                    raise ValueError("Expected absolute path for "+k)
        label = "kr.fracs.registration." + role
        yield dict(Label=label, UserName=user, WorkingDirectory=str(root.parent),
                   ProgramArguments=[sys.executable, "-u", str(root/script)],
                   EnvironmentVariables=env, RunAtLoad=True, KeepAlive=True,
                   ThrottleInterval=15, ExitTimeOut=30, Umask=0o077)


if __name__ == "__main__":
    os.umask(0o077)
    config = json.loads(Path(sys.argv[1]).read_text())
    output = Path(sys.argv[2])
    definitions = list(jobs(config))
    output.mkdir(mode=0o700, parents=True, exist_ok=True)
    for job in definitions:
        with (output/(job["Label"]+".plist")).open("xb") as dest:
            plistlib.dump(job, dest)
