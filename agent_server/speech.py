"""Turns the tutor's lines into speech with a cloud voice, so questions sound like questions.

The phone's own text-to-speech reads every line flat. Azure Speech comes first because SSML
lets us raise the pitch at the end of a question; ElevenLabs is the backup. Without keys, or
when both fail, the server answers 503 and the phone speaks with its own voice.
Keys come from the laptop environment (start_agent_server.command reads them from Keychain).
Only Python's standard library is used.
"""

import json
import logging
import os
import re
import threading
import time
import urllib.error
import urllib.request
from xml.sax.saxutils import escape

log = logging.getLogger("agent_server")

AZURE_VOICE = os.environ.get("AZURE_SPEECH_VOICE", "en-US-EmmaNeural")  # picked by the user from seven samples
ELEVENLABS_VOICE = os.environ.get("ELEVENLABS_VOICE_ID", "EXAVITQu4vr4xnSDxMaL")  # "Sarah", a default voice; free plans cannot use library voices over the API
ELEVENLABS_MODEL = os.environ.get("ELEVENLABS_MODEL", "eleven_flash_v2_5")
TIMEOUT_SECONDS = 2.0   # short, so a stalled request is retried before the phone gives up (5 s)
CACHE_LIMIT = 300
# How far the end of a question rises; Azure neural voices keep it natural up to about this.
QUESTION_RISE = "+18%"
# The default pace felt slow while building; a little faster keeps lines short to sit through.
SPEAKING_RATE = os.environ.get("AZURE_SPEECH_RATE", "+10%")


def split_last_question(text):
    """(lead, question): the question the line ends on, or ("", "") when it ends otherwise."""
    text = text.strip()
    if not text.endswith("?"):
        return "", ""
    cut = max(text.rfind(".", 0, len(text) - 1), text.rfind("!", 0, len(text) - 1),
              text.rfind("?", 0, len(text) - 1))
    return text[:cut + 1].strip(), text[cut + 1:].strip()


def azure_ssml(text, voice=AZURE_VOICE):
    """SSML that lifts the last words of a closing question, as people do when they ask."""
    lead, question = split_last_question(text)
    if not question:
        body = escape(text.strip())
    else:
        words = question.split()
        tail = max(1, min(3, len(words) // 3 or 1))   # the last few words carry the rise
        start, end = " ".join(words[:-tail]), " ".join(words[-tail:])
        body = (escape(lead) + " " if lead else "") + escape(start) + (
            ' <prosody pitch="%s">%s</prosody>' % (QUESTION_RISE, escape(end)))
    return ('<speak version="1.0" xml:lang="en-US"><voice name="%s"><prosody rate="%s">%s</prosody></voice></speak>'
            % (escape(voice), escape(SPEAKING_RATE), body.strip()))


def parse_azure_recognition(payload):
    """(text, confidence); ("", 0.0) when nothing was said."""
    if payload.get("RecognitionStatus") != "Success":
        return "", 0.0
    best = (payload.get("NBest") or [{}])[0]
    text = (best.get("Display") or payload.get("DisplayText") or "").strip()
    return text, float(best.get("Confidence", 0.0) if text else 0.0)


class Speech:
    def __init__(self):
        self.azure_key = os.environ.get("AZURE_SPEECH_KEY", "")
        self.azure_region = os.environ.get("AZURE_SPEECH_REGION", "")
        self.eleven_key = os.environ.get("ELEVENLABS_API_KEY", "")
        self.cache = {}
        self.lock = threading.Lock()

    @property
    def can_listen(self):
        return bool(self.azure_key and self.azure_region)

    def transcribe(self, wav):
        """Azure speech-to-text for a short 16 kHz WAV. Returns (text, confidence)."""
        request = urllib.request.Request(
            "https://%s.stt.speech.microsoft.com/speech/recognition/conversation/cognitiveservices/v1"
            "?language=en-US&format=detailed&profanity=raw" % self.azure_region,
            data=wav,
            headers={"Ocp-Apim-Subscription-Key": self.azure_key,
                     "Content-Type": "audio/wav; codecs=audio/pcm; samplerate=16000",
                     "Accept": "application/json"},
            method="POST")
        started = time.time()
        with urllib.request.urlopen(request, timeout=TIMEOUT_SECONDS) as response:
            text, confidence = parse_azure_recognition(json.loads(response.read()))
        log.info("heard %r (confidence %.2f) in %.2f s", text, confidence, time.time() - started)
        return text, confidence

    @property
    def available(self):
        return bool((self.azure_key and self.azure_region) or self.eleven_key)

    def synthesize(self, text):
        """@return (mp3 bytes, provider name), or (None, None) when no voice service worked"""
        text = re.sub(r"\s+", " ", text).strip()[:400]
        with self.lock:
            if text in self.cache:
                return self.cache[text], "cache"
        # Azure twice: a single stall is common, and the other service speaks in another voice.
        for name, call in (("azure", self._azure), ("azure", self._azure),
                           ("elevenlabs", self._eleven)):
            try:
                started = time.time()
                audio = call(text)
            except (urllib.error.URLError, OSError, ValueError) as error:
                log.warning("voice %s failed: %s", name, error)
                continue
            if not audio:
                continue
            log.info("voice %s took %.2f s for %d characters", name, time.time() - started, len(text))
            with self.lock:
                if len(self.cache) >= CACHE_LIMIT:
                    self.cache.pop(next(iter(self.cache)))
                self.cache[text] = audio
            return audio, name
        return None, None

    def _azure(self, text):
        if not (self.azure_key and self.azure_region):
            return None
        request = urllib.request.Request(
            "https://%s.tts.speech.microsoft.com/cognitiveservices/v1" % self.azure_region,
            data=azure_ssml(text).encode("utf-8"),
            headers={"Ocp-Apim-Subscription-Key": self.azure_key,
                     "Content-Type": "application/ssml+xml",
                     "X-Microsoft-OutputFormat": "audio-24khz-48kbitrate-mono-mp3",
                     "User-Agent": "BonusGlass"},
            method="POST")
        with urllib.request.urlopen(request, timeout=TIMEOUT_SECONDS) as response:
            return response.read()

    def _eleven(self, text):
        if not self.eleven_key:
            return None
        request = urllib.request.Request(
            "https://api.elevenlabs.io/v1/text-to-speech/%s?output_format=mp3_44100_64" % ELEVENLABS_VOICE,
            data=json.dumps({"text": text, "model_id": ELEVENLABS_MODEL}).encode("utf-8"),
            headers={"xi-api-key": self.eleven_key, "Content-Type": "application/json",
                     "Accept": "audio/mpeg"},
            method="POST")
        with urllib.request.urlopen(request, timeout=TIMEOUT_SECONDS) as response:
            return response.read()
