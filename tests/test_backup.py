import io
import os
import unittest
from cryptography.exceptions import InvalidTag
from DB import backup


class ArchiveTest(unittest.TestCase):
    def test_authenticated_stream(self):
        data = os.urandom(backup.BLOCK * 2 + 15)
        key = os.urandom(32)
        output = io.BytesIO()
        backup.encrypt(io.BytesIO(data), output, key)
        blob = output.getvalue()
        self.assertEqual(data, b''.join(backup.chunks(io.BytesIO(blob), key)))
        self.assertNotIn(data[:64], blob)
        with self.assertRaises(InvalidTag):
            list(backup.chunks(io.BytesIO(blob), os.urandom(32)))
        for damaged in (blob[:-1], blob + b'x', blob[:100] + bytes([blob[100] ^ 1]) + blob[101:]):
            with self.assertRaises((InvalidTag, ValueError)):
                list(backup.chunks(io.BytesIO(damaged), key))
