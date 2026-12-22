# ADR-0297: How long the oldest message has waited is read from the count of arrivals

**Status:** Accepted

## Context

On call, the first question about a backlog is how old it is, and Rahdar only said how many messages wait. Fifty thousand
messages are a second's work for one consumer and a day's for another, so a rule on their number pages for the wrong ones.

Asking the broker is no answer for all of them. Kafka can find the time of one offset with a read per partition, RabbitMQ
gives the time of the first message only when its publisher set one, and Artemis has to browse the queue.

## Decision

Rahdar already stores how many messages have ever arrived. With 1,000 counted and 40 waiting, the oldest that waits is the
961st, and it arrived when the counter passed 960. The time of that sample is the answer (`OldestWaiting`). No broker is
asked, and it is the same for every system that counts arrivals.

- It is as fine as the samples, about a minute for a busy subscription.
- The search ends after a day, at a counter that fell, and at a gap in the samples. The wait is then a lower bound, given as
  "over" that time. A rule fires on a lower bound that is long enough, and is not ended by one that is not.
- It holds for what is read in order. With priorities, or messages put back, a single message can have waited longer.
- A node that was not read lately is not judged, and leaves the others only a lower bound. After a failover the partner
  answers for the lost node.
## Consequences

A rule on `oldestWaiting`, in seconds, asks the question people ask. A rule for longer than a day never fires, and the form
says so.

Of a log with several partitions read as one, the sum hides which partition waits: 40 records left on one of them for hours
look like the last 40 of all. There the wait is only a lower bound too, and the exact one needs a count for each partition.
