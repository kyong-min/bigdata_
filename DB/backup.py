"""Local MySQL snapshot and isolated disaster recovery (macOS)."""
import argparse
import fcntl
import hmac
import hashlib
import plistlib
import os
from pathlib import Path
import re
import struct
import subprocess as sp
import sys
import tempfile
from datetime import datetime, timezone

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

BIN = Path('/usr/local/mysql/bin')
SCHEMA = Path(__file__).resolve().with_name('employee_access_db.sql')
EXTRA = SCHEMA.with_name('upgrade_enrollment.sql').read_bytes()
TABLES = re.findall(r'CREATE TABLE IF NOT EXISTS (\w+)', SCHEMA.read_text() + EXTRA.decode())
LEGACY = b'FRACS-DB1' + hashlib.sha256(SCHEMA.read_bytes()).digest()
MAGIC = b'FRACS-DB2' + hashlib.sha256(SCHEMA.read_bytes()+EXTRA).digest()
BLOCK = 1024 * 1024


def private(name, directory=False):
    path = Path(os.environ[name])
    if (not path.is_absolute() or path.is_symlink() or path.stat().st_mode & 0o077
            or path.resolve().is_relative_to(SCHEMA.parents[1])
            or not (path.is_dir() if directory else path.is_file())):
        raise ValueError(name)
    return path.resolve()


def command(tool):
    # Dedicated local socket and credentials, independent of application logins.
    socket = Path(os.environ['BACKUP_SOCKET'])
    if not socket.is_absolute() or not socket.is_socket():
        raise ValueError('socket')
    return [BIN / tool, '--defaults-file=' + str(private('BACKUP_CNF')),
            '--no-login-paths', '--protocol=SOCKET', '--socket=' + str(socket),
            '--default-character-set=utf8mb4']


def chunks(stream, key):
    header = stream.read(len(MAGIC) + 16)
    if len(header) != len(MAGIC) + 16 or not header.startswith((MAGIC, LEGACY)):
        raise ValueError('header')
    key = AESGCM(hmac.digest(key, header, 'sha256'))
    index = 0
    while True:
        size, = struct.unpack('>I', stream.read(4))
        if not 16 <= size <= BLOCK + 16:
            raise ValueError('length')
        block = key.decrypt(index.to_bytes(12, 'big'), stream.read(size), header)
        if not block:
            if not index or stream.read(1):
                raise ValueError('end')
            return
        yield block
        index += 1


def encrypt(stream, output, key):
    header = MAGIC + os.urandom(16)
    output.write(header)
    key = AESGCM(hmac.digest(key, header, 'sha256'))
    index = 0
    while True:
        data = stream.read(BLOCK)
        blob = key.encrypt(index.to_bytes(12, 'big'), data, header)
        output.write(struct.pack('>I', len(blob)) + blob)
        if not data:
            return
        index += 1


def snapshot(folder, key, db, keep):
    if not re.fullmatch('[a-zA-Z][a-zA-Z0-9_]{0,63}', db) or keep < 2:
        raise ValueError('configuration')
    args = command('mysqldump') + [
        '--single-transaction', '--quick', '--hex-blob', '--no-tablespaces',
        '--set-gtid-purged=OFF', '--skip-triggers', '--no-create-info',
        '--skip-add-locks', '--skip-disable-keys', '--complete-insert', db, *TABLES]
    name = datetime.now(timezone.utc).strftime('fracs-%Y%m%dT%H%M%S%fZ.enc')
    with tempfile.NamedTemporaryFile(dir=folder) as out:
        with sp.Popen(args, stdout=sp.PIPE, stderr=sp.DEVNULL) as proc:
            try:
                encrypt(proc.stdout, out, key)
            finally:
                proc.stdout.close()
            if proc.wait():
                raise RuntimeError('dump')
        out.flush()
        os.fsync(out.fileno())
        out.seek(0)
        for _ in chunks(out, key):
            pass
        os.link(out.name, folder / name)
    files = sorted(p for p in folder.iterdir()
                   if re.fullmatch(r'fracs-\d{8}T\d{12}Z\.enc', p.name))
    for old in files[:-keep]:
        if old.name < name and not old.is_symlink():
            old.unlink()
    print(name)


def recover(stream, key, target):
    if not re.fullmatch(r'fracs_recovery_[a-z0-9_]{1,40}', target):
        raise ValueError('target')
    mysql = command('mysql') + ['--binary-mode', '--skip-force', '--local-infile=0']
    sp.run(mysql, input=f'CREATE DATABASE `{target}` CHARACTER SET utf8mb4;'.encode(),
           check=True, stderr=sp.DEVNULL)
    # Install triggers only after loading historic rows to avoid replaying approvals.
    base, delimiter, triggers = SCHEMA.read_bytes().rpartition(b'DELIMITER //')
    more, extra_delim, extra_triggers = EXTRA.partition(b'DELIMITER //')
    base += more
    triggers += b'\n' + extra_delim + extra_triggers
    guard = SCHEMA.with_name('upgrade_registration_api.sql').read_bytes()
    if b'CREATE TRIGGER IF NOT EXISTS require_api_identity' not in guard:
        raise ValueError('registration guard')
    triggers += b'\n' + guard
    if not extra_delim or not delimiter or b'CREATE TRIGGER' not in triggers:
        raise ValueError('schema')
    with sp.Popen(mysql + [target], stdin=sp.PIPE, stderr=sp.DEVNULL) as proc:
        proc.stdin.write(base + b'\n')
        for data in chunks(stream, key):
            proc.stdin.write(data)
        proc.stdin.write(b'\n' + delimiter + triggers + b'\n')
        proc.stdin.write(b'UPDATE employee_access SET access_enabled=0;\n'
                         b'UPDATE face_registrar SET enabled=0;\n'
                         b'DELETE FROM face_importer;\n')
        proc.stdin.close()
        if proc.wait():
            raise RuntimeError('restore')
    print('격리 복구 완료. 출입과 등록은 차단 상태입니다.')


def schedule():
    config = {name: os.environ[name] for name in (
        'BACKUP_SOCKET', 'BACKUP_CNF', 'BACKUP_DIR', 'BACKUP_KEY',
        'BACKUP_DB', 'BACKUP_KEEP') if name in os.environ}
    plistlib.dump(dict(
        Label='kr.fracs.backup',
        ProgramArguments=[sys.executable, str(Path(__file__).resolve()), 'backup'],
        EnvironmentVariables=config,
        StartCalendarInterval=dict(Hour=2, Minute=0),
        StandardOutPath=str(Path.home() / 'Library/Logs/fracs-backup.log'),
        StandardErrorPath=str(Path.home() / 'Library/Logs/fracs-backup.error.log'),
    ), sys.stdout.buffer)


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest='action', required=True)
    sub.add_parser('schedule')
    sub.add_parser('backup')
    sub.add_parser('verify').add_argument('file')
    restore = sub.add_parser('restore')
    restore.add_argument('file')
    restore.add_argument('target')
    args = parser.parse_args()
    folder = private('BACKUP_DIR', True)
    secret = private('BACKUP_KEY')
    if secret.is_relative_to(folder) or secret.stat().st_size != 32:
        raise ValueError('key')
    key = secret.read_bytes()
    if args.action in ('backup', 'schedule'):
        if private('BACKUP_CNF').is_relative_to(folder):
            raise ValueError('credentials')
        if args.action == 'schedule':
            command('mysqldump')
            return schedule()
    with os.fdopen(os.open(folder / '.backup.lock', os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600), 'r+') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        if args.action == 'backup':
            snapshot(folder, key, os.getenv('BACKUP_DB', 'employee_access_db'),
                     int(os.getenv('BACKUP_KEEP', '7')))
            return
        path = folder / args.file
        if path.parent != folder or path.is_symlink() or not path.is_file():
            raise ValueError('file')
        with path.open('rb') as stream:
            for _ in chunks(stream, key):
                pass
            print('백업 무결성 확인 완료')
            if args.action == 'restore':
                stream.seek(0)
                recover(stream, key, args.target)


if __name__ == '__main__':
    os.umask(0o077)
    try:
        main()
    except Exception as error:
        sys.exit('백업/복구 실패 (' + type(error).__name__ + '). 미완료 복구 DB 사용 금지.')
