# Security policy

Plowmap runs on town servers and receives GPS positions from town vehicles, so please report
vulnerabilities privately through
[GitHub security advisories](https://github.com/lobojoel2003/Plowmap/security/advisories/new)
rather than in a public issue. You will get an answer within a week.

## Supported versions

Security fixes go into the latest minor release.

## Deployment notes

- Set a long, unique `ADMIN_PASSWORD` and serve Plowmap over HTTPS; set `ORIGIN` to the
  public HTTPS address.
- Keep the solver service on a private network: it has no authentication of its own.
- Driver PINs are hashed with scrypt; sign-in attempts are rate limited. Use 6 or more digits.
- Live truck positions are hidden from the public map unless the town turns them on.
- The Android app allows plain HTTP so towns can use a server on their own network; use
  HTTPS for anything reachable from the internet.
