# ADR-0302: Channels are told about approval requests with the decision

- Status: accepted. Amends [ADR-0183](0183-plugin-notices-travel-the-alert-delivery-queue.md): the product sends such notices
  itself, and an approval provider that was disabled sends none. Amends
  [ADR-0301](0301-a-plugins-approval-policies-wait-and-take-over-when-it-is-disabled.md): routes are handed over too.
- Date: 2026-12-22

## Context

Approvers got an inbox item and nothing else. Whoever does not look at the console found out too late. A plugin could tell
channels, by reading the events after a cursor of its own.

## Decision

**The notice is queued in the transaction of the event.** `kernel.approval` publishes `HeldRequestChanged` where it makes,
decides or ends a request, and `feature.alerting` listens and writes to `alert_delivery`. The kernel knows no feature. There
is no cursor and no relay: what is undone was told to nobody, and only the instance whose update won publishes at all.

- **All of one transaction is written together, right before it commits.** Disabling a plugin can cancel a thousand
  requests. The order within the transaction is kept.
- **A failure loses the notices and not the decision.** They have one savepoint, so all of that transaction are lost, and each
  statement has two seconds. Otherwise a fault in alerting would stop every vote and every expiry. It is logged as an
  error; the inbox item is there in any case. Everything in there is plain SQL, also what belongs to other modules: a
  repository that fails marks the whole transaction as one to roll back, which no savepoint undoes.
- **With alerting switched off nobody listens.** What happens meanwhile is not told later.
- **Maintenance does not silence it.** That is when people have to be asked.
- **An end waits for its start.** `alert_delivery.subject_id` names the request, and a notice waits while an older one about
  the same request does.

### Routes

- **One for each channel**, so a channel is never told twice. It says which events, how much, and which environments and
  clusters. Both limits have to match when both are set, as in a policy.
- **`MINIMAL` names no resource, cluster or person.** `SUMMARY` adds the operation's summary, who asked, where and until
  when. Neither has parameters, reasons or error texts.
- **A request that also acts on a cluster the route excludes is told as `MINIMAL`.** Sending nothing would leave an approver
  out, and the summary can name the other cluster. The request keeps its clusters in `also_cluster_ids`, because the sealed
  parameters are gone when it ends. That column is for telling and never for deciding (ADR-0298).
- **A limited route hears nothing about the whole installation**, whose summaries can name any cluster. Somebody needs a
  route without limits for those.
- **The limits are ids and not foreign keys.** A route to one cluster must not become a route to all when that is deleted.
- **A change passes the gate** like one of a channel, with the same permission.

### Beside a plugin that tells channels itself

A route names the plugin it stands aside for. While that plugin decides, the route is silent about what the plugin held. That
is worked out at each event and not switched, so it follows the commit that disables the plugin, on any way and by any
instance, and it follows back when the plugin is enabled again.

- **An upgrade brings no routes**, so nothing is told twice until somebody makes one.
- **A new route stands aside by itself** when the plugin that decides has sent something to the channel in the last 30 days.
  That is read from the delivery log, so it sees no further back than alert history is kept. With a shorter retention a
  plugin that seldom writes is not noticed. Whoever wants both can say so, and the list then says that the channel is
  probably told twice.
- **A route that is handed over waits.** It is silent about everything until the plugin is disabled. One that was made or
  changed here is never overwritten. One that has started and that nobody changed here follows a later hand-over, and
  stays when that is withdrawn.
- **The request to disable the plugin shows every route that starts by it,** and is pinned to them: those handed over, those
  from an earlier hand-over, and those made here that stand aside for it.
- **While the plugin is failed, incompatible or needs a restart, its routes stay silent** and say that nobody tells the
  channel now. The plugin catches up when it runs, and nothing can be decided until then.
- **What the switch cancels is told by Rahdar**, because the plugin is on its way out. What a disabled approval provider still
  queues is dropped: it would be the second notice. Any other plugin is heard until it stops, because nobody says it in
  its place and it takes it as sent.
- **A file hands routes over only while a plugin decides.** Without one nothing has to wait, and a route is set on its channel.

## Consequences

- A burst of requests is a burst of notices. There is no hourly limit, because reaching it could not refuse a decision.
- A plugin that is enabled again and reads on from its old cursor tells what the switch cancelled once more. It should move
  its cursor to the present when it starts.
- **What a plugin had not sent yet when it was disabled is lost, however much it is,** except the cancellations. Usually that
  is seconds. A relay that was behind for a day loses a day. Its channels should be up to date before it is disabled.
- While an older release still runs beside this one, what it decides is not told by a route.

## Alternatives considered

- **A job that reads the events after a cursor.** It works, and adds a delay, a cursor and a moment at which two readers
  hand over to each other.
- **Failing the decision when a notice cannot be queued.** It is the stronger promise and makes approvals depend on alerting.
- **Leaving out what a route may not name.** The summary is one sentence written by each operation, so nothing can be cut
  from it.
