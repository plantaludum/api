# Delivery and deployment

This folder holds everything about how a change to the API is verified, delivered and deployed.
Each step of the delivery gets its own page here.

| Page | Content |
| --- | --- |
| [Continuous integration](continuous-integration.md) | The checks that run on each push and pull request, the commit message rule, how to reproduce a failure locally, and how the images are published |
| [Branches and promotion](branching.md) | What `staging` and `main` are for, how to promote `staging` to production, which commits can be promoted, and the rules of both branches on GitHub |
| [Releases](releases.md) | How to prepare a release, how the version is computed, how to write a commit for the changelog, what the publication does and how to run it again |
| [Deploy and roll back](deploy-and-rollback.md) | What a deployment does, where to follow it, what to do when a step fails, how to go back to a previous version with its schema, and what a deployment of the web app does on the machine |
| [Architecture](architecture.md) | The services of the production stack, its networks, volumes and names, and what the Internet can reach |
| [Configuration](configuration.md) | Every variable and secret of `/etc/plantaludum`, which service reads it, how to apply a change, and the deployment key with its GitHub secrets |
| [First deployment](first-deployment.md) | From a new machine to a running service, step by step. Also [how to add the web app to a stack that already runs](first-deployment.md#add-the-web-app-to-a-running-stack) |
| [Outgoing mail](mail.md) | The mail service, its DNS records, the mail port, and how to check a delivery |
| [Backups](backups.md) | What is saved, where, the daily run, the restore test and the restore |
| [Observability in production](observability.md) | Access to Grafana, dashboards, retention, and each alert with what to do |

The files these pages describe are in [`deploy/`](../../deploy). Its
[local variant](../../deploy/local/README.md) runs the production stack on a developer machine.
