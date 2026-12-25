# RabbitMQ

RabbitMQ 3.13 or later with the plugin `rabbitmq_management`.

```json
{ "managementUrls": ["https://rabbit-1.example.com:15671", "https://rabbit-2.example.com:15671"],
  "amqpEndpoints": ["amqps://rabbit-1.example.com:5671"],
  "credentials": { "username": "rahdar" } }
```

- **`managementUrls`** (required): `http` on 15672, `https` on 15671. Rahdar tries them in order.
- **`amqpEndpoints`** (recommended): `amqp` on 5672, `amqps` on 5671. Browsing a stream and sending a message need them. Without them
  Rahdar only manages.
- **`eventVhost`**: the virtual host of the event exchange, `/` unless they moved it.
- With a bearer token and no password, leave `credentials` out: the person chooses the token in the form.

## The account

The tag `monitoring` alone is not enough: RabbitMQ leaves out what is in a virtual host the account has no permission on, and does not say so.

```bash
rabbitmqctl add_user rahdar                      # asks for the password; the person runs this one
rabbitmqctl set_user_tags rahdar monitoring
rabbitmqctl set_permissions -p 'orders' rahdar '^$' '^$' '^$'    # once for each virtual host
```

`^$` matches no name: the account sees what is there and changes nothing. Shovels need the tag `policymaker` too, and browsing a stream needs
read permission on it. For sending, purging or creating from Rahdar, ask what the team wants and widen those patterns.

## When the check fails

| It says | Do |
| --- | --- |
| Not a RabbitMQ management API | `rabbitmq-plugins enable rabbitmq_management`, or correct the path prefix |
| Authorization | Give the `monitoring` tag |
| Data plane unreachable | Correct the AMQP endpoints, or leave them out to manage only |
| Version not supported | A node is older than 3.13 |

The user `guest` signs in from localhost only. More: <https://rahdar.dev/guide/rabbitmq>.
