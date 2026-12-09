import type { Screen } from "./engine.ts";

export const DEFAULT_WINDOW = { width: 1920, height: 1080, guiScale: 2 };

export type Window = { width: number; height: number; guiScale: number };

export function parseWindow(text: string): Window | undefined {
  const size = text.match(/(\d{3,5})\s*[x*]\s*(\d{3,5})/i);
  if (!size) return undefined;
  const rest = text.replace(size[0], " ");
  const scale = rest.match(/(?:gui|scale|@)\s*(\d)/i) ?? rest.match(/(?:^|\s)(\d)(?:\s|$)/);
  const width = Number(size[1]), height = Number(size[2]);
  const guiScale = scale ? Number(scale[1]) : DEFAULT_WINDOW.guiScale;
  if (width < 320 || height < 240 || width > 16384 || height > 16384 || guiScale < 1 || guiScale > 8) return undefined;
  return { width, height, guiScale };
}

export function screenOf(window: Window): Screen {
  return { width: Math.floor(window.width / window.guiScale), height: Math.floor(window.height / window.guiScale) };
}

export function windowText(window: Window): string {
  return `${window.width}x${window.height} at gui scale ${window.guiScale}`;
}
