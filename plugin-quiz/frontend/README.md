# Quiz frontend

Quiz and Attendance use the same vendored [SDK 0.2.0](https://github.com/dwspurpleteam/frontend-sdk/commit/e41a95a) as Meet. Run `npm ci`, `npm test` and `npm pack ./dist` in the SDK checkout to rebuild the archive. Update all three vendor copies and lockfiles together. See [integration pins](../contracts/v1/integration-pins.json) for the SHA-256 digest.

Quiz calls `init({ hostOrigin, activationId, pluginId: 'quiz' }).getLaunchParams()`. Attendance uses `init().getLaunchParams()`. Both require MessageChannel v2.

Run npm ci and npm run dev. The standalone UI demo is http://localhost:5173/?demo.
