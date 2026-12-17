# ExcellentEconomy (modified)

A modified version of [ExcellentEconomy](https://github.com/nulli0n/ExcellentEconomy) by NightExpress (upstream commit `a449ea85367043a95d3af3060633448dfd43e2eb`). This is not an official release and is not supported by the original author.

- `vendor/` contains the original upstream source.
- `src/main/java/` contains the modified files (2026) and the added `resetmoney` package, which provides durable, transaction-ID based debit/credit receipts on the native SQLite storage.
- `patch-upstream.py` and `build.sh` apply the changes and build the plugin (Java 25). Dependency jars are not included; adjust the paths in `dependency-lock.json`.

## License

GPL-3.0, the same as upstream. See [LICENSE](LICENSE).
