# ADR-0310: A service account is a user that nobody is

- **Status**: accepted
- **Date**: 2026-12-24
- **Deciders**: Mahdi Amirabdollahi

## Context

A token acted as the person who made it. A pipeline's token therefore stopped when that person's account was disabled, and
the audit trail named them for what the pipeline did. Installations worked around it with a shared local user, which has a
password somebody knows, counts as an approver and an administrator, and can approve what its own token asked for.

## Decision

1. **A service account is a row of `app_user`** whose provider is `#service`: no password, no external subject, and no
   provider can have that name, because a single sign-on registration's name is part of an address. Roles, teams, tokens, limits, the audit trail and the approval gate
   work on it unchanged.
2. **It is never counted as a person**: not as an approver or holder of a permission, not as an administrator when the last
   one is protected, not in the list of users, and it cannot be a plugin installer.
3. **Whoever could have used its token may not approve what it asks for.** The account records who created it and each token
   records everyone who was shown one of its secrets, revoked tokens included. The other approver rules look at these people
   too: an approver may not share an email address or identity with one of them, and an access change by any of them, or by
   a service account the requester knows, ends the request's chance of approval. Without this one person could ask with the
   token and approve as themselves.
4. **It and its tokens are made by a signed-in administrator of users.** They could give themselves any role already, so
   this adds no power. Creating and rotating a token both go through the approval gate, because each hands somebody a secret. A role that requires a second factor asks it of the session that makes the token; a single sign-on session is
   taken as verified, because that provider asks for its own.
5. **None can be created while a replica of an older release runs**, because that release would count it as a person.

## Consequences

- An administrator who creates the account and all its tokens leaves the approving to others, so an installation needs two
  approvers besides them.
- An account created or a token rotated by several people excludes all of them for good. Creating a new account is the way
  back.
- Going back to an older release with service accounts present lets that release count them as people. Disable them first.

## Alternatives considered

- **A table of its own.** Every foreign key to a user, from tokens to approvals to the audit trail, would need a second one.
- **A `kind` column.** The provider already says how an account signs in, and "not at all" is an answer to that.
- **Letting team admins create them.** Deferred until somebody asks: it needs a rule for what a team's account may do
  outside the team.
