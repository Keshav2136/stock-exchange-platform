#!/usr/bin/env python3
"""CLI demo entry point.

Usage:
    python3 demo.py                 # both strategies, seed 42
    python3 demo.py --seed 7 --steps 252 --strategy ma
    python3 demo.py --help
"""

from quant.cli import main

if __name__ == "__main__":
    raise SystemExit(main())
