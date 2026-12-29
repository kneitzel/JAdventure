[English](ASSUMPTIONS.md) · [Deutsch](ASSUMPTIONS_de.md) · [Guide index](README.md)

# Assumptions

## Implementation choices

**A-168.** Use a local listener on `127.0.0.1:8790`.
Java generation uses the schema from `protocol`.
[P212](ACCEPTANCE.md#p212-check-the-server-and-contract)

**A-171.** The file store uses a writable directory. Player names are unique after locale-independent lowercasing and fit the address syntax. A different name yields a different address. The previous file remains available at its original address.
[P215](ACCEPTANCE.md#p215-check-the-player-json-round-trip)

---

[English](ASSUMPTIONS.md) · [Deutsch](ASSUMPTIONS_de.md) · [Guide index](README.md)
