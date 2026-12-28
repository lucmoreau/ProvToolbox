

class Map(dict):
    """Java's java.util.Map, for the generated code: a Python dict, which also has the methods that the generated code calls.

    get(k) is dict's, and so gives None for a key that is absent, as Java gives null."""

    def put(self, k, v):
        self[k] = v
        return self  # Allow method chaining

    def toString(self):
        return dict(self)

    def size(self):
        return len(self)

    def containsKey(self, k):
        return k in self
