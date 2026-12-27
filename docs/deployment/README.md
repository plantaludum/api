# Delivery and deployment

This folder holds everything about how a change to the API is verified, delivered and deployed.
Each step of the delivery gets its own page here.

| Page | Content |
| --- | --- |
| [Continuous integration](continuous-integration.md) | The checks that run on each push and pull request, the commit message rule, how to reproduce a failure locally, and how the images are published |
| [Architecture](architecture.md) | The services of the production stack, its networks, volumes and names, and what the Internet can reach |
| [Configuration](configuration.md) | Every variable and secret of `/etc/plantaludum`, which service reads it, and how to apply a change or another version |
| [First deployment](first-deployment.md) | From a new machine to a running service, step by step |
| [Outgoing mail](mail.md) | The mail service, its DNS records, the mail port, and how to check a delivery |
| [Backups](backups.md) | What is saved, where, the daily run, the restore test and the restore |
| [Observability in production](observability.md) | Access to Grafana, dashboards, retention, and each alert with what to do |

The files these pages describe are in [`deploy/`](../../deploy). Its
[local variant](../../deploy/local/README.md) runs the production stack on a developer machine.
