import pytest

from deckforge.assistant import Assistant, desktop_app


def test_opens_only_when_something_answers():
    opened = []
    Assistant("http://localhost:8080", probe=lambda _: True, window=opened.append).open()
    assert opened == ["http://localhost:8080"]
    with pytest.raises(ValueError, match="Nothing is running"):
        Assistant("http://localhost:8080", probe=lambda _: False, window=opened.append).open()
    assert len(opened) == 1
    with pytest.raises(ValueError):
        Assistant("file:///c:/x")


def test_desktop_app_is_preferred(tmp_path, monkeypatch):
    monkeypatch.setenv("APPDATA", str(tmp_path))
    monkeypatch.setenv("PROGRAMDATA", str(tmp_path / "none"))
    assert desktop_app() == ""
    entry = tmp_path / r"Microsoft\Windows\Start Menu\Programs" / "Open WebUI.lnk"
    entry.parent.mkdir(parents=True, exist_ok=True)
    entry.write_text("x")
    assert desktop_app() == str(entry)
    assert desktop_app("none") == ""
    launched = []
    Assistant("http://localhost:8080", probe=lambda _: False, app=desktop_app(), launch=launched.append).open()
    assert launched == [str(entry)]
