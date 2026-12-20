# OBDb test data

Vehicle signal definitions and test cases from the OBDb (https://github.com/OBDb), by OBDb
contributors, licensed under CC BY-SA 4.0 (https://creativecommons.org/licenses/by-sa/4.0/).
Unlike the rest of this repository, the files in this folder are under that license.

They check that this library decodes replies the way the OBDb defines them.

`seat-ibiza/` comes from https://github.com/OBDb/Seat-Ibiza at commit
`4188a889ab090e52869456e46a2322c25d1f516b`:

- `default-excerpt.json` is adapted from `signalsets/v3/default.json`: only 8 of its commands are
  kept, otherwise unchanged.
- `test_cases/<year>-<command>.yaml` are unmodified copies of
  `tests/test_cases/<year>/commands/<command>.yaml`, renamed.
