import struct
import unittest
from unittest.mock import patch

from fastapi import HTTPException
from fracs import registration_api as api


class RegistrationAPI(unittest.TestCase):
    def setUp(self):
        self.account = ("api_example", "/private/example")
        self.ticket = api.Ticket(self.account, ("A",), "NENMNSNEN", 0)
        self.addCleanup(api.pending.clear)

    def test_ticket_bound_to_actor_and_phase(self):
        token = api.issue(self.ticket, 60)
        with self.assertRaises(HTTPException):
            api.consume(("api_other", "/private/other"), token, False)
        with self.assertRaises(HTTPException):
            api.consume(self.account, token, True)
        self.assertIs(api.consume(self.account, token, False), self.ticket)
        with self.assertRaises(HTTPException):
            api.consume(self.account, token, False)

    def test_superseded_and_expired_tickets(self):
        first = api.issue(self.ticket, 60)
        second = api.issue(self.ticket, 0)
        for token in (first, second):
            with self.assertRaises(HTTPException):
                api.consume(self.account, token, False)
        self.assertFalse(api.pending)

    def test_all_nine_frames_checked_again(self):
        packet = struct.pack(">HH", 240, 320) + bytes(240*320*3*9)
        with (patch.object(api.enrollment.liveness, "open_model"),
              patch.object(api.enrollment, "Capture") as capture):
            instance = capture.return_value
            instance.accept.return_value = None
            instance.jpeg = b"server portrait"
            self.assertEqual(api.verify_frames(self.ticket.poses, packet), instance.jpeg)
            self.assertEqual(instance.poses, self.ticket.poses)
            self.assertEqual(instance.accept.call_count, 9)
            instance.accept.side_effect = [None]*8 + ["bad pose"]
            with self.assertRaises(ValueError):
                api.verify_frames(self.ticket.poses, packet)
            for malformed in (packet[:-1], packet+b"x", bytes(4)):
                with self.assertRaises(ValueError):
                    api.verify_frames(self.ticket.poses, malformed)
