# Outgoing mail

The stack sends two kinds of e-mail: the messages of Keycloak (password reset, e-mail
verification) and the alerts of Grafana. Both leave through the `mail` service, a Postfix server
that only sends. It listens on no public port and has no mailbox.

| | |
| --- | --- |
| Sender | `no-reply@plantaludum.org` (`no-reply@<MAIL_DOMAIN>`) |
| Name announced | `mail.plantaludum.org` (`MAIL_HOSTNAME`) |
| Signature | DKIM, domain `plantaludum.org`, selector `plantaludum` (`DKIM_SELECTOR`) |
| Accepted from | The `mail` network only: Keycloak and Grafana, without an account |
| Accepted senders | Addresses of `plantaludum.org` only |
| Queue | The volume `mail_queue`: a message a server did not accept yet is tried again, also after a restart |

A receiving server trusts a message when the DNS records below say that this machine may send
for the domain. Without them the mail lands in the spam folder or is refused.

## DNS records

`<IP>` is the public address of the machine.

| Type | Name | Value | Why |
| --- | --- | --- | --- |
| `A` | `mail.plantaludum.org` | `<IP>` | The name the server announces must resolve to it |
| `PTR` (reverse DNS) | `<IP>` | `mail.plantaludum.org` | Set in the Hetzner console, on the address of the server, not in the DNS zone |
| `TXT` | `plantaludum.org` | `v=spf1 a:mail.plantaludum.org -all` | SPF: only this machine sends for the domain |
| `TXT` | `plantaludum._domainkey.plantaludum.org` | The record of the DKIM key (below) | DKIM: the public key of the signature |
| `TXT` | `_dmarc.plantaludum.org` | `v=DMARC1; p=quarantine; rua=mailto:<your mailbox>` | DMARC: what to do with a message that fails both checks, and where to send reports |

Add an `AAAA` record and its reverse DNS too if the machine sends over IPv6, and `ip6:` to the
SPF record.

If the domain already sends mail from elsewhere (a mailbox provider), keep one SPF record and add
`a:mail.plantaludum.org` to it. A domain with two SPF records fails SPF.

### The DKIM key

The mail service creates the key at its first start, when `/etc/plantaludum/dkim` is empty:

```sh
deploy/stack.sh up -d mail
sudo cat /etc/plantaludum/dkim/plantaludum.org.txt
```

The file holds the record to publish, in the syntax of a zone file:

```
plantaludum._domainkey  IN  TXT  ( "v=DKIM1; h=sha256; k=rsa; s=email; "
    "p=MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8A…" "…" )
```

The value of the record is the text between the quotes, joined without the quotes:
`v=DKIM1; h=sha256; k=rsa; s=email; p=MIIB…`.

`plantaludum.org.private`, next to it, is the private key. It never leaves the machine, except
for the copy of the operator ([Configuration](configuration.md#keep-a-copy)). A later start keeps
an existing key.

To replace the key, remove both files, run `deploy/stack.sh up -d --force-recreate mail`, and
publish the new record.

## Port 25 at Hetzner

A server delivers to another one on port 25. Hetzner blocks outgoing ports 25 and 465 on a new
server. Ask for the unblocking in the Hetzner console (a limit request for the server). Hetzner
sets its own conditions for it.

Check from the machine:

```sh
nc -vz -w 5 gmail-smtp-in.l.google.com 25
```

Until the port is open, the messages wait in the queue, and the mail service logs
`Connection timed out`. Use the relay below in the meantime.

## Relay through another SMTP service

When port 25 stays blocked, or when the address of the machine has a bad reputation, send through
an SMTP service. Fill `/etc/plantaludum/mail.env`:

```sh
RELAYHOST=[smtp.example.net]:587
RELAYHOST_USERNAME=<account>
RELAYHOST_PASSWORD=<password>
```

then run `deploy/stack.sh up -d`. Nothing else changes: Keycloak and Grafana keep the same
settings, and the service still signs with DKIM. Follow what the SMTP service asks for SPF,
usually an `include:` in the SPF record. Port 587 is not blocked.

## Settings of the two senders

- **Grafana**: set in the Compose file (`GF_SMTP_*`). Nothing to do.
- **Keycloak**: the realm holds its mail settings, and the imported file has none. Set them once
  after the first start ([First deployment](first-deployment.md#7-realm-settings)):

  | Setting (*Realm settings* → *Email*) | Value |
  | --- | --- |
  | From | `no-reply@plantaludum.org` |
  | From display name | `Plantaludum` |
  | Host | `mail` |
  | Port | `587` |
  | Encryption | none |
  | Authentication | off |

No encryption and no account: the connection never leaves the `mail` network of the machine, and
the mail service accepts that network only. The service encrypts towards the receiving servers
when they offer it.

## Check a delivery

1. Send a message. In the Keycloak console: *Realm settings* → *Email* → *Test connection* sends
   to the address of the signed-in administrator. Or ask for a password reset from the login page.
2. Read the log of the mail service:

   ```sh
   deploy/stack.sh logs --since 10m mail | grep 'status='
   ```

   `status=sent (250 …)` means the receiving server accepted the message. `status=deferred`
   means it waits in the queue, with the reason. `status=bounced` means it was refused.
3. Open the message in the mailbox and read its headers. `Authentication-Results` must show
   `spf=pass`, `dkim=pass` and `dmarc=pass`.

The queue:

```sh
deploy/stack.sh exec mail mailq          # messages that wait
deploy/stack.sh exec mail postqueue -f   # try them again now
```

| Symptom in the log | Cause |
| --- | --- |
| `Connection timed out` to port 25 | Port 25 is blocked: ask Hetzner, or use the relay |
| `Sender address rejected` or `Recipient address rejected: Access denied` | The sender is not an address of `MAIL_DOMAIN` |
| `Recipient address rejected: Domain … does not accept mail` | The domain of the recipient has no mail server |
| `550` with a mention of SPF, DKIM or reputation | A DNS record is missing or wrong, or the address is listed: check the records, then use the relay |
| Nothing at all | Keycloak has no mail settings, or the message was never sent: read `deploy/stack.sh logs keycloak` |

In the [local variant](../../deploy/local/README.md) the service relays to a catcher instead of
the Internet, and <http://localhost:8025> shows every message.
