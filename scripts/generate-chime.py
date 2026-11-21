"""Generate a short two-note countdown reminder as 24 kHz mono PCM."""

import math
import struct
import sys
import wave

RATE = 24000


def note(frequency, duration):
    length = round(RATE * duration)
    for index in range(length):
        seconds = index / RATE
        attack = min(1.0, seconds / 0.015)
        release = max(0.0, (1.0 - index / length) ** 2)
        sample = 9200 * attack * release * math.sin(2 * math.pi * frequency * seconds)
        yield struct.pack("<h", round(sample))


with wave.open(sys.argv[1], "wb") as output:
    output.setnchannels(1)
    output.setsampwidth(2)
    output.setframerate(RATE)
    output.writeframes(b"".join(note(784, 0.22)) + bytes(RATE // 25 * 2) + b"".join(note(1046.5, 0.42)))
