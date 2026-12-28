"""python -m deckforge [serve [--pair] [--demo] | tray | autostart on|off | desk]"""

import argparse
import sys


def main() -> None:
    parser = argparse.ArgumentParser(prog="deckforge")
    sub = parser.add_subparsers(dest="command")
    run = sub.add_parser("serve", help="talk to the phone, in this window (default)")
    run.add_argument("--pair", action="store_true", help="show a code to pair another phone")
    run.add_argument("--demo", action="store_true", help="pretend PC: no screen switching")
    run.add_argument("--hands", choices=["none", "local"], default="local", help="where hand data goes")
    sub.add_parser("tray", help="the same, as an icon next to the clock")
    sub.add_parser("autostart", help="start the tray app at sign-in").add_argument("switch", choices=["on", "off"])
    sub.add_parser("desk", help="switch back to the desk screen")
    args = parser.parse_args()

    if args.command == "tray":
        from deckforge.tray import run_tray

        run_tray()
    elif args.command == "autostart":
        from deckforge.autostart import set_autostart

        set_autostart(args.switch == "on")
        print(f"Start at sign-in: {args.switch}")
    elif args.command == "desk":
        from deckforge.agent import DESKTOP
        from deckforge.config import load_config
        from deckforge.display import use_only

        use_only(load_config(DESKTOP / "config")["desk_monitor_id"])
    else:
        from deckforge.agent import Agent, set_up_logging

        set_up_logging()
        try:
            agent = Agent(demo=getattr(args, "demo", False), pair=getattr(args, "pair", False))
        except (ValueError, RuntimeError) as exc:
            sys.exit(str(exc))
        agent.hub.target = getattr(args, "hands", "local")
        print(f"DeckForge is listening. PC address: {agent.address}  port: {agent.port}")
        if agent.pairing:
            print(f"Pairing code: {agent.pairing.code}  (valid for 5 minutes)")
        try:
            agent.run()
        except KeyboardInterrupt:
            pass
        except OSError as exc:
            sys.exit(f"Could not listen on port {agent.port}: {exc}")


if __name__ == "__main__":
    main()
