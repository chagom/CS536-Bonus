"""What is on the board at each recorded step, read from recordings/<name>_events.txt and its
MISTAKE notes. Rails: RJ1 = J-side +, RJ2 = J-side −, RA2 = A-side +, RA1 = A-side −.
A wire end off the board (Arduino header) is "OFF"; "RA1:?" is a known rail at an unknown column. Each step lists only what changed; the
state is cumulative. Fields marked in UNSURE come from a short spoken note and need a look at
the step's still before they are trusted.
"""

LED_KIT04 = {
    "circuit": "led",
    "steps": {
        1: {"resistor": ("I10", "G15")},
        2: {"led": ("A21", "A22")},
        3: {"buttons": [("E8", "F8", "E10", "F10")]},
        4: {"red_lead": "RJ1:1"},                  # note: "to the first column"
        5: {"black_lead": "RJ2:4"},                # note: "column 4"
        6: {"wire+red": ("RJ1:5", "I8")},          # note: "i8 and 5"
        7: {"wire+black": ("RJ2:15", "E22")},      # note: "near 15 and e22"
        9: {"wire+yellow": ("B21", "F19")},        # note: "f19"
        10: {"wire+yellow": ("B21", "F18")},
        13: {"wire+yellow": ("C21", "F15")},       # note: "f15 and c21"
    },
    "unsure": {7: "black jumper rail column is 'near 15'"},
}

LED_KIT03 = {
    "circuit": "led",
    "steps": {
        1: {"resistor": ("I10", "G15")},
        2: {"led": ("A26", "A27")},
        3: {"buttons": [("E8", "F8", "E10", "F10")]},
        4: {"red_lead": "RJ1:2"},
        5: {"black_lead": "RJ2:2"},
        6: {"wire+red": ("RJ1:5", "J8")},
        7: {"wire+black": ("RJ2:28", "E27")},
        9: {"wire+yellow": ("C26", "F20")},
        10: {"wire+yellow": ("C26", "F18")},
        13: {"wire+yellow": ("C26", "F15")},
    },
    "unsure": {},
}

RUNNER_DEMO02 = {
    "circuit": "runner",
    "steps": {
        1: {"oled": ("E14", "E17")},
        2: {"buttons": [("D4", "G4", "D6", "G6")]},
        3: {"buttons": [("D4", "G4", "D6", "G6"), ("D24", "G24", "D26", "G26")]},
        4: {"red_lead": "RA2:2"},
        5: {"black_lead": "RA1:2"},
        6: {"wire+black1": ("RA1:17", "A17")},
        7: {"wire+black2": ("RA1:4", "A4")},
        8: {"wire+black3": ("RA1:24", "A24")},
        9: {"wire+blue": ("A15", "OFF")},
        10: {"wire+yellow": ("A14", "OFF")},
        11: {"wire+white": ("A6", "OFF")},
        12: {"wire+green": ("A26", "OFF")},
        14: {"wire+red": ("RA2:16", "A17")},
        15: {"wire+red": ("RA2:16", "A16")},       # note: "16" (moved straight to the fix?)
        18: {"wire+red": ("RA2:16", "A16")},
    },
    "unsure": {15: "the note '16' may mean the end went to A16, not A14"},
}

RUNNER_DEMO01 = {
    "circuit": "runner",
    "steps": {
        1: {"oled": ("E14", "E17")},
        2: {"buttons": [("D4", "G4", "D6", "G6")]},
        3: {"buttons": [("D4", "G4", "D6", "G6"), ("D24", "G24", "D26", "G26")]},
        4: {"red_lead": "RA2:2"},                  # note: "2nd part of plus rail"
        5: {"black_lead": "RA1:1"},                # note: "1st of - rail"
        6: {"wire+black1": ("RA1:17", "A17")},
        7: {"wire+black2": ("RA1:6", "A4")},       # note: "6th hole of - rail"
        8: {"wire+black3": ("RA1:29", "A24")},     # note: "the second last - rail"
        9: {"wire+blue": ("A15", "OFF")},
        10: {"wire+yellow": ("A14", "OFF")},
        11: {"wire+white": ("A6", "OFF")},
        12: {"wire+green": ("A26", "OFF")},
        14: {"wire+red": ("RA2:16", "A18")},       # note: "A18"
        15: {"wire+red": ("RA2:16", "C14")},       # note: "c14"
        18: {"wire+red": ("RA2:16", "A16")},
    },
    "unsure": {4: "'2nd part of plus rail' is not a column", 8: "'second last' rail hole"},
}

CONTROLLED01 = {   # home, sitting, night with the desk lamp; truth from _truth.txt (rails corrected)
    "circuit": "led",
    "turned": True,   # these home recordings need the app's "board turned" labels
    "steps": {
        2: {"resistor": ("I10", "G15")},
        3: {"led": ("A26", "A27")},
        4: {"buttons": [("E8", "F8", "E10", "F10")]},
        5: {"wire+yellow": ("C26", "F15")},
        6: {"red_lead": "RJ1:2"},
        7: {"black_lead": "RJ2:2"},
        8: {"wire+red": ("RJ1:5", "J8")},
        9: {"wire+black": ("RJ2:28", "E27")},
        11: {"wire+yellow": None},
        12: {"wire+yellow": ("C26", "F20")},
        13: {"wire+yellow": ("C26", "F15")},
    },
    "unsure": {},
}

RUNNER05 = {   # home, sitting, daylight plus desk lamp; Arduino above the board (A side)
    "circuit": "runner",
    "turned": True,
    "steps": {
        2: {"oled": ("E14", "E17")},
        3: {"buttons": [("D4", "G4", "D6", "G6")]},
        4: {"buttons": [("D4", "G4", "D6", "G6"), ("D24", "G24", "D26", "G26")]},
        5: {"red_lead": "RA2:2"},
        6: {"black_lead": "RA1:2"},
        # The jumpers were not plugged straight (the frames show rail ends up to 4 columns off
        # the plan), so only their rail and board ends are known: "?" matches any rail column.
        7: {"wire+black1": ("RA1:?", "A17")},
        8: {"wire+red": ("RA2:?", "A16")},
        9: {"wire+black2": ("RA1:?", "A4")},
        10: {"wire+black3": ("RA1:?", "A24")},
        11: {"wire+blue": ("A15", "OFF")},
        12: {"wire+yellow": ("A14", "OFF")},
        13: {"wire+white": ("A6", "OFF")},
        14: {"wire+green": ("A26", "OFF")},
        16: {"wire+yellow": ("A15", "OFF"), "wire+blue": ("A14", "OFF")},   # swapped at the board end
        18: {"wire+yellow": ("A14", "OFF"), "wire+blue": ("A15", "OFF")},
    },
    "unsure": {},
}

RECORDINGS = {
    "x3pro-demo-stand-kit-04": LED_KIT04,
    "x3pro-demo-stand-kit-03": LED_KIT03,
    "x3pro-runner-demo-stand-kit-02": RUNNER_DEMO02,
    "x3pro-runner-demo-stand-kit-01": RUNNER_DEMO01,
    "x3pro-controlled-01": CONTROLLED01,
    "x3pro-runner-05": RUNNER05,
}


def state_at(truth, step):
    """Everything on the board at this step."""
    state = {}
    for number in sorted(truth["steps"]):
        if number > step:
            break
        state.update(truth["steps"][number])
    return {k: v for k, v in state.items() if v is not None}   # None: taken off
