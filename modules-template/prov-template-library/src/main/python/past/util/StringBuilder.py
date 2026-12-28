

class StringBuilder:
    def __init__(self):
        self._strings = []

    def append(self, s):
        # as Java writes null, true and false
        self._strings.append("null" if s is None else str(s).lower() if isinstance(s, bool) else str(s))
        return self  # Allow method chaining

    def toString(self):
        return ''.join(self._strings)

    def clear(self):
        self._strings = []

    def length(self):
        return sum(len(s) for s in self._strings)


