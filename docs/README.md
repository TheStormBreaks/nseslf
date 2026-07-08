# PRISM Risk Containment Framework

This workspace contains a compact prototype for an exchange-scale real-time risk containment framework inspired by NSE PRISM.

## Architecture

- C engine: high-speed risk evaluation, collateral utilization, and penalty logic.
- Java orchestration: startup, monitoring, and dispatch coordination.
- Oracle SQL: persistence layer for members, positions, and penalty events.

## Build and Run

### C Engine

```bash
gcc -O3 -std=c11 -Wall -Wextra -o src/c/risk_engine.exe src/c/risk_engine.c -lm
./src/c/risk_engine.exe
```

### Java Orchestrator

```bash
javac -d out src/java/com/nse/prism/PrismOrchestrator.java
java -cp out com.nse.prism.PrismOrchestrator
```

## Notes

- The code intentionally models the regulatory concepts from the request rather than implementing a full exchange production stack.
- Oracle integration is represented as SQL scripts for schema creation and persistence design.
