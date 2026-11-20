"""Holds the model's reply to the help level the phone reports, whatever the prompt achieved.

The phone sends "help": {"level", "problem", "line", "enforce"} with each turn. Below level 4,
while a problem is open:
- levels 0-2: no hole, rail or Arduino pin names, and no fix verbs;
- level 3: no fix verbs;
- event turns stay quiet about the problem: only the board_found greeting and a short
  "it works now" confirmation get through.
A user turn that breaks the rule hears the level's fixed sentence ("line") instead; an event
turn says nothing. Concept answers (why an LED needs a resistor, what SDA does) pass, as they
name no spot on this board.
With no problem open (level 0), the level 1-2 word rule still holds while NO_PROBLEM_RULE is on:
a reply that names a spot or a fix hears FALLBACK, an event says nothing, and "Next: ..." is kept
only when it names neither.
"""

import re

HOLE = re.compile(r"\b[A-J][1-9][0-9]?\b")
RAIL = re.compile(r"\bR[AJ][12]\b|(?<![\w+-])[+-] ?rail\b|\b(?:plus|minus|positive|negative) rail\b", re.I)
PIN = re.compile(r"\bpin \d{1,2}\b|\bD\d{1,2}\b|\b(?:5V|3\.3V|GND|VIN|SDA|SCL) pin\b"
                 r"|\bArduino'?s (?:5V|3\.3V|GND|VIN|SDA|SCL|pin)\b", re.I)
FIX = re.compile(r"\b(?:move|swap|unplug|reverse)\b|\bswitch (?:it|them|the|those|these)\b"
                 r"|\b(?:plug|insert|put|stick|push)\b[^.?!]{0,40}\b(?:in|into)\b"
                 r"|\bshould (?:go|be) (?:in|into|on|to)\b"
                 r"|(?:^|[.!?]\s+)(?:connect|reconnect|attach|add|pull)\b", re.I)
# For a level with no fixed sentence (an answer at level 0).
FALLBACK = "Have another look at the diagram and the board."
# Proposed default, open to change: hold level 0 with no problem to the level 1-2 rule.
NO_PROBLEM_RULE = True
WORKS = re.compile(r"\b(?:works?|working|lit|lights? up|on now)\b", re.I)


def violation(text, level):
    """@return the name of the first rule the text breaks at this level, or None"""
    checks = [("fix", FIX)] if level == 3 else [("hole", HOLE), ("rail", RAIL), ("pin", PIN), ("fix", FIX)]
    for name, pattern in checks:
        if text and pattern.search(text):
            return name
    return None


def gate(reply, turn):
    """@return (the reply to send, the rules that fired joined by ",", or None)"""
    help_state = turn.get("help") or {}
    level, problem = help_state.get("level"), help_state.get("problem")
    if not help_state.get("enforce", True) or not isinstance(level, int) or level >= 4:
        return reply, None
    if not problem:
        if not NO_PROBLEM_RULE:
            return reply, None
        level = 0
    out, rules = dict(reply), []
    speak = out.get("speak")
    if speak:
        rule = violation(speak, level)
        if turn.get("kind") == "event" and not problem:
            if rule:
                out["speak"] = None
                rules.append("event_" + rule)
        elif turn.get("kind") == "event":
            greeting = turn.get("snapshot", {}).get("trigger") == "board_found"
            confirmation = WORKS.search(speak) and len(speak.split()) <= 12
            if rule or not (greeting or confirmation):
                out["speak"] = None
                rules.append("event_" + (rule or "quiet"))
        elif rule:
            out["speak"] = help_state.get("line") or FALLBACK
            rules.append(rule)
    progress = out.get("progress")
    if progress and progress.get("next_step") and (problem or violation(progress["next_step"], level)):
        out["progress"] = dict(progress, next_step="")   # shown on the phone as "Next: ..."
        rules.append("next_step")
    look = out.get("look")
    if look and violation(look.get("seen"), level):
        out["look"] = dict(look, seen="")   # shown on the phone as "AI sees · ..."
        rules.append("seen")
    glasses = out.get("glasses")
    if glasses and violation(glasses.get("message"), level):
        out["glasses"] = None
        rules.append("glasses")
    return out, ",".join(rules) or None
