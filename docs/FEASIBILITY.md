# Xbox 360 feasibility plan

## Why this branch exists

The PS3 project already contains substantial lifting, HLE, renderer, localization, Android, and VM work. This repository isolates the Xbox 360 question so that a second binary/runtime route can be measured without disturbing that work.

## First decision gate

Continue only if the title can be unpacked and the XEX can be analyzed with a practical amount of manual work. A successful container parse is not yet evidence that the full port will be easier.

## Evidence to collect

- title ID, media ID, and XEX version;
- imports and kernel dependencies;
- executable section layout and compression/encryption state;
- number of unresolved or dynamically generated code paths;
- first visible frame and input path under the chosen runtime;
- graphics/runtime work required beyond the ReXGlue baseline.

## Comparison rule

Do not compare the Xbox route with the entire historical PS3 effort. Compare it with the PS3 route's remaining blockers: gameplay scene composition, RSX/GPU synchronization, Android GPU performance, audio, and release validation.
