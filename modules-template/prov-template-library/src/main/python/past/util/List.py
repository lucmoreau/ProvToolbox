

class List(list):
    """Java's java.util.List, for the generated code: a Python list, which also has the methods that the generated code calls."""

    def put(self, k, v):
        self[k] = v
        return self  # Allow method chaining

    def toString(self):
        return list(self)

    def append(self, o):
        super().append(o)
        return self  # Allow method chaining

    def size(self):
        return len(self)

    def get(self, k):
        return self[k]
