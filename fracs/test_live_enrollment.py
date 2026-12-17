import unittest
from types import SimpleNamespace
from unittest.mock import patch
import numpy as np

if __package__:
    from . import enrollment as live
else:
    import enrollment as live


class CaptureTest(unittest.TestCase):
    def setUp(self):
        self.frame = np.random.default_rng(0).integers(45,210,(320,320,3),np.uint8)
        self.points = [SimpleNamespace(x=.25,y=.25) for _ in range(468)]
        for index,x,y in [(0,.75,.75),(33,.35,.4),(263,.65,.4),(1,.5,.53)]:
            self.points[index] = SimpleNamespace(x=x,y=y)

    def test_quality(self):
        self.assertIsNone(live.quality(self.frame,self.points))
        for level in (0,125,255):
            self.assertTrue(live.quality(np.full_like(self.frame,level),self.points))
        self.points[1].x = .7
        self.assertTrue(live.quality(self.frame,self.points))

    def test_capture(self):
        state = live.Capture()
        self.assertRegex(state.poses, r"^N([EMS]N){4}$")
        with (patch.object(live.liveness,"check_pose",return_value=self.points) as pose,
              patch.object(live.identity,"feature",return_value=np.array([1.,0.])) as feature):
            self.assertIsNone(state.accept(None,self.frame))
            with self.assertRaises(ValueError):
                state.accept(None,self.frame)
            feature.return_value = np.array([0.,1.])
            with self.assertRaises(ValueError):
                state.accept(None,np.roll(self.frame,1,axis=0))
            self.assertEqual(len(state.signatures),1)
            feature.return_value = np.array([1.,0.])
            state = live.Capture()
            for i in range(9):
                self.assertIsNone(state.accept(None,np.roll(self.frame,i,axis=0)))
                self.assertEqual(pose.call_args.args[2],state.poses[i])
            self.assertEqual(len(state.signatures),9)
            self.assertTrue(state.jpeg.startswith(b"\xff\xd8"))

    def test_timeout(self):
        with patch.object(live.time,"monotonic",side_effect=[0,0,46]):
            with self.assertRaises(ValueError):
                live.capture(None,None,"A")
