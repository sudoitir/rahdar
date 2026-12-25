# Apache Artemis

One broker's management address is enough. Rahdar finds the others from it.

```json
{ "seedUrls": ["https://artemis-1.example.com:8161/console/jolokia"],
  "credentials": { "username": "rahdar" } }
```

- **`seedUrls`**: recommend two brokers of different pairs, so that one being down does not matter.
- **`managementUrlPattern`**: only when the other brokers' management address differs from the first one's in more than the host, such as
  `"https://{host}:8443/console/jolokia"`. `{host}` is the whole host name.
- **`coreCredentials`**: only when messages use another account than management.

## The account

It needs a role that management accepts (`etc/management.xml`, or `management` permissions in `etc/broker.xml`), the same on every broker.
The person makes the user, on the running broker and from the instance's `bin` folder, and types the password when it asks:

```bash
./artemis user add --user-command-user rahdar --role ROLE
```

The administrator's role is `amq` or `admin` in a default install: look in `etc/artemis-roles.properties`. For less, give a role of its own the rights that the cluster's **Supported features** lists after
registering: it shows the exact snippet for each. On a broker only the closest match counts, so a new entry must name every role that needs
the access, not only this one.

## When the check fails

| It says | Look at |
| --- | --- |
| Unreachable | The console may listen on localhost only: the `binding` in `etc/bootstrap.xml` |
| Refused, with a correct password | `etc/jolokia-access.xml`: its rules on origin and host |
| Other nodes found but not reached | The `managementUrlPattern`, or give that node's address by hand in the form's check |
| Already registered | Rahdar knows a broker by its NodeID. One restored from another's data directory carries the same one |

More: <https://rahdar.dev/guide/artemis>.
