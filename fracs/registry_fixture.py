"""In-memory registry for storage unit tests only."""
from contextlib import contextmanager


class Fixture:
    def __init__(self):
        self.rows = {}

    @contextmanager
    def session(self):
        yield self

    def gallery(self):
        return []

    def photo(self, emp):
        return self.rows[emp][1]

    def commit(self, emp, jpeg, vector, matches):
        self.rows[emp] = ("TEST", jpeg)
