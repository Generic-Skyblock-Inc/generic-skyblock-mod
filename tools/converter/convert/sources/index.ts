import type { Source } from "../engine.ts";
import { feesh } from "./feesh.ts";
import { firmament } from "./firmament.ts";
import { noamm } from "./noamm.ts";
import { nofrills } from "./nofrills.ts";
import { odin } from "./odin.ts";
import { sba } from "./sba.ts";
import { sbo } from "./sbo.ts";
import { skyblocker } from "./skyblocker.ts";
import { skyhanni } from "./skyhanni.ts";
import { skyocean } from "./skyocean.ts";

export const sources: Source[] = [skyhanni, skyblocker, odin, noamm, nofrills, firmament, skyocean, feesh, sba, sbo];
