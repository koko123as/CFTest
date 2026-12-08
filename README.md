# CFTest 测速结果

本分支只存放 CFTest 定时自动测速上传的结果，不含代码。

- `results/latest.json`：最近一次测速
- `results/history/YYYY-MM/YYYY-MM-DD_HHmmss.json`：每次测速一份

字段：`startedAt`/`finishedAt`（带时区）、`rounds`、`network`、`ipVersion`、`config`、`best`、`results`（`ip`、`colo`、`lossPercent`、`latencyMs`、`downloadMBps`、`sent`、`received`）。
