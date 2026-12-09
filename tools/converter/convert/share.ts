export function shareJson(config: Record<string, unknown>, setups: Record<string, unknown> = {}): string {
  return JSON.stringify(Object.keys(setups).length ? { v: 1, config, setups } : { v: 1, config });
}

export async function shareCode(config: Record<string, unknown>, setups: Record<string, unknown> = {}): Promise<string> {
  const bytes = new TextEncoder().encode(shareJson(config, setups));
  const stream = new Blob([bytes]).stream().pipeThrough(new CompressionStream("gzip"));
  const gz = new Uint8Array(await new Response(stream).arrayBuffer());
  let binary = "";
  for (let i = 0; i < gz.length; i += 0x8000) binary += String.fromCharCode(...gz.subarray(i, i + 0x8000));
  return "GSM1:" + btoa(binary);
}

export function configFile(config: Record<string, unknown>): string {
  return JSON.stringify(config, null, 2) + "\n";
}
