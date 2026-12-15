# Quiz frontend

The shared frontend SDK is installed from GitHub Packages. Set NODE_AUTH_TOKEN with read:packages before npm ci. CI uses its GitHub token; grant the plugins repository read access to the SDK package. Never commit tokens.

The @dwspurpleteam/plugin-frontend-sdk dependency in package.json is an npm alias. After the SDK PR merges, change the target package name after npm: in that one dependency entry (and its published version when upgrading), then run npm install --package-lock-only. Imports stay unchanged. The SDK publish workflow includes the branch in the package name: use the actual published name of the target branch.

Run npm ci and npm run dev. The standalone UI demo is http://localhost:5173/?demo.
