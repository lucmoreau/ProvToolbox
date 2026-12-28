import threading


class AtomicInteger:
    """Java's java.util.concurrent.atomic.AtomicInteger: the counters of the generated IdentifierRegistry."""

    _lock = threading.Lock()  # one for all the counters, so that each of them is only its value

    def __init__(self, value=0):
        self._value = value

    def get(self):
        return self._value

    def set(self, value):
        with AtomicInteger._lock:
            self._value = value

    def getAndAdd(self, delta):
        with AtomicInteger._lock:
            old = self._value
            self._value = old + delta
            return old

    def getAndIncrement(self):
        return self.getAndAdd(1)

    def getAndDecrement(self):
        return self.getAndAdd(-1)

    def __repr__(self):
        return str(self._value)
