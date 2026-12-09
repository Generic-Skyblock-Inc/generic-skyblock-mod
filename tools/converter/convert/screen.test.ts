import { test } from "node:test";
import assert from "node:assert/strict";
import { DEFAULT_WINDOW, parseWindow, screenOf, windowText } from "./screen.ts";

test("a window is read from the usual ways of writing it", () => {
  assert.deepEqual(parseWindow("1920x1080 gui 2"), { width: 1920, height: 1080, guiScale: 2 });
  assert.deepEqual(parseWindow("2560 x 1440 scale 3"), { width: 2560, height: 1440, guiScale: 3 });
  assert.deepEqual(parseWindow("3840*2160 4"), { width: 3840, height: 2160, guiScale: 4 });
  assert.deepEqual(parseWindow("1280x720"), { width: 1280, height: 720, guiScale: DEFAULT_WINDOW.guiScale });
});

test("a window that makes no sense is refused", () => {
  for (const text of ["", "big", "100x100", "1920x1080 gui 0", "1920x1080 gui 9", "99999x1080"]) {
    assert.equal(parseWindow(text), undefined, text);
  }
});

test("the screen is the window in gui scaled pixels", () => {
  assert.deepEqual(screenOf(DEFAULT_WINDOW), { width: 960, height: 540 });
  assert.deepEqual(screenOf({ width: 2560, height: 1440, guiScale: 3 }), { width: 853, height: 480 });
  assert.equal(windowText({ width: 2560, height: 1440, guiScale: 3 }), "2560x1440 at gui scale 3");
});
