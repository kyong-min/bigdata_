"""Enrollment is restricted to the dedicated OS group, never a supplied username."""
import os
import sys

GROUP = "fracs-enrollers"


def _posix_member():
    import grp
    import pwd

    uid = os.geteuid()
    if uid != os.getuid() or os.getgid() != os.getegid():
        return False
    user = pwd.getpwuid(uid)
    gid = grp.getgrnam(GROUP).gr_gid
    # Check the live directory as well as the process credentials after revocation.
    return (gid == os.getegid() or gid in os.getgroups()) and gid in os.getgrouplist(
        user.pw_name, user.pw_gid)


def _windows_member():
    import pywintypes
    import win32api
    import win32security

    try:
        account = win32api.GetComputerName() + "\\" + GROUP
        sid, _, kind = win32security.LookupAccountName(None, account)
        return (kind == win32security.SidTypeAlias
                and win32security.CheckTokenMembership(None, sid))
    except pywintypes.error:
        return False


def require_admin():
    try:
        if os.name == "posix" and _posix_member():
            return
        if os.name == "nt" and _windows_member():
            return
    except (KeyError, OSError, ImportError, AttributeError, ValueError):
        pass
    raise PermissionError("얼굴 등록 권한이 없습니다. fracs-enrollers 그룹과 로그인 상태를 확인하세요.")


if __name__ == "__main__":
    try:
        require_admin()
    except PermissionError as error:
        sys.exit(str(error))
    print("얼굴 등록 권한이 확인되었습니다.")
