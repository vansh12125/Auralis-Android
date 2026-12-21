# Auralis v0.3.1

## Fixed: more resilient Piped fallback

- Discover currently monitored Piped instances dynamically from the official Piped instance directory.
- Try the last known working instance first.
- Cache the directory for 30 minutes to avoid fetching it for every search/playback.
- Keep a larger built-in fallback list in case the directory itself cannot be reached.
- Show a useful diagnostic with the number of tried instances and recent connection errors.

## Notes

Piped is a third-party community-operated service. Auralis can discover and rotate instances, but cannot guarantee availability if a VPN, network, or provider blocks all reachable instances.
