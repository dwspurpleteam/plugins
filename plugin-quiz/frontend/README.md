# Quiz frontend

The shared frontend SDK is installed from GitHub Packages. Set NODE_AUTH_TOKEN with read:packages before npm ci. CI uses its GitHub token; grant the plugins repository read access to the SDK package. Never commit tokens.

Run npm ci and npm run dev. The standalone UI demo is http://localhost:5173/?demo.
