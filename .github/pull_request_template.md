## What and why

<!-- What does this change, and why? Link the issue: "Fixes #123". -->

## How it was tested

<!-- Unit tests, the simulator (which demo scenario), or a real car and adapter (which ones). -->

## Checklist

- [ ] `./gradlew check` passes locally
- [ ] Commit messages follow Conventional Commits (`type(scope): summary`)
- [ ] Tests added or updated for behaviour changes
- [ ] `obd/` still doesn't depend on `app/`; no `java.*` or Android APIs in `obd-core` common code
- [ ] Public library API changed: `.api` files updated with `./gradlew updateKotlinAbi`, KDoc and `obd/README.md` updated
- [ ] Anything that changes the car's state stays behind the write guard and asks the user in the app
- [ ] No VIN or other personal data in code, tests, screenshots or logs
