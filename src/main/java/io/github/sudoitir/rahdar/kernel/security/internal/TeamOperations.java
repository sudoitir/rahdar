package io.github.sudoitir.rahdar.kernel.security.internal;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.AccessOperation;
import io.github.sudoitir.rahdar.kernel.security.PatternKind;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamMemberEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamMemberRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamPatternEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamPatternRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.TeamRepository;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.MemberRequest;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.PatternRequest;
import io.github.sudoitir.rahdar.kernel.security.web.TeamViews.PrincipalType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The gated operations of {@link TeamService}. */
@Configuration(proxyBeanMethods = false)
class TeamOperations {

    private static final String LABEL_PATTERN = "Pattern";
    private static final String UNIT_MEMBER = "member";
    private static final String TEAM_ID = "The id of the team.";
    private static final String MEMBER_ID = "The id of the membership, as the team lists it.";
    private static final String ROLE_ID = "The id of the team role.";

    record CreateTeam(String name) {}

    record RenameTeam(UUID teamId, String name, String seen) {}

    record DeleteTeam(UUID teamId, String seen) {}

    record AddPattern(UUID teamId, UUID clusterId, PatternKind kind, String pattern) {}

    record RemovePattern(UUID teamId, UUID patternId) {}

    record AddMember(
            UUID teamId,
            PrincipalType principalType,
            UUID userId,
            String providerId,
            String groupName,
            UUID roleId,
            String seen) {}

    record ChangeMemberRole(UUID teamId, UUID memberId, UUID roleId, String seen) {}

    record RemoveMember(UUID teamId, UUID memberId, String seen) {}

    private final TeamRepository teams;
    private final TeamPatternRepository patterns;
    private final TeamMemberRepository members;
    private final AccessWords words;
    private final AccessStates states;
    private final ApproverAccess approvers;
    private final ScopeHierarchy clusters;

    TeamOperations(
            TeamRepository teams,
            TeamPatternRepository patterns,
            TeamMemberRepository members,
            AccessWords words,
            AccessStates states,
            ApproverAccess approvers,
            ScopeHierarchy clusters) {
        this.teams = teams;
        this.patterns = patterns;
        this.members = members;
        this.words = words;
        this.states = states;
        this.approvers = approvers;
        this.clusters = clusters;
    }

    @Bean
    GatedOperation<CreateTeam> teamCreateOperation(TeamService service) {
        return new AccessOperation<>("team.create", CreateTeam.class) {
            @Override
            public String summary(CreateTeam p) {
                return "Create team " + p.name();
            }

            @Override
            public List<DisplayRow> display(CreateTeam p) {
                return List.of(DisplayRow.of("Team", p.name()));
            }

            @Override
            public Effect estimate(CreateTeam p) {
                return new Effect(1, "team", etag(p.name().toLowerCase()), null);
            }

            @Override
            public void replay(CreateTeam p) {
                service.create(p.name());
            }
        };
    }

    @Bean
    GatedOperation<RenameTeam> teamRenameOperation(TeamService service) {
        return new AccessOperation<>("team.rename", RenameTeam.class) {
            @Override
            public String summary(RenameTeam p) {
                return "Rename team " + team(p.teamId()).getName() + " to " + p.name();
            }

            @Override
            public List<DisplayRow> display(RenameTeam p) {
                return ChangedRows.of(new DisplayRow("Team", team(p.teamId()).getName(), p.name()));
            }

            @Override
            public Effect estimate(RenameTeam p) {
                return new Effect(1, "team", states.teamName(p.teamId()), null);
            }

            @Override
            public void replay(RenameTeam p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<DeleteTeam> teamDeleteOperation(TeamService service) {
        return new AccessOperation<>("team.delete", DeleteTeam.class) {
            @Override
            public Set<Trait> traits(DeleteTeam p) {
                return access(approvers.armed());
            }

            @Override
            public String summary(DeleteTeam p) {
                return "Delete team " + team(p.teamId()).getName();
            }

            @Override
            public List<DisplayRow> display(DeleteTeam p) {
                return List.of(
                        new DisplayRow("Team", team(p.teamId()).getName(), null),
                        new DisplayRow(
                                "Members",
                                joined(members.findByTeamId(p.teamId()).stream().map(words::member)),
                                null),
                        new DisplayRow(
                                "Patterns",
                                joined(patterns.findByTeamId(p.teamId()).stream()
                                        .map(TeamPatternEntity::getPattern)),
                                null),
                        new DisplayRow(
                                "Shares",
                                String.valueOf(states.sharesOf(p.teamId()).size()),
                                null));
            }

            @Override
            public Effect estimate(DeleteTeam p) {
                return new Effect(
                        members.countByTeamId(p.teamId()),
                        "members",
                        states.team(p.teamId()),
                        "Removes the team's patterns, memberships and shares.");
            }

            @Override
            public void replay(DeleteTeam p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<AddPattern> teamPatternAddOperation(TeamService service) {
        return new AccessOperation<>("team.pattern.add", AddPattern.class) {
            @Override
            public Set<Trait> traits(AddPattern p) {
                return access(approvers.armed());
            }

            @Override
            public String summary(AddPattern p) {
                return "Give team " + team(p.teamId()).getName() + " the "
                        + p.kind().name().toLowerCase() + " pattern " + p.pattern();
            }

            @Override
            public List<DisplayRow> display(AddPattern p) {
                return List.of(
                        DisplayRow.of("Team", team(p.teamId()).getName()),
                        DisplayRow.of("Kind", p.kind().name()),
                        DisplayRow.of(LABEL_PATTERN, p.pattern()),
                        DisplayRow.of("Cluster", clusterLabel(p.clusterId())));
            }

            @Override
            public Effect estimate(AddPattern p) {
                return new Effect(1, "pattern", etag(p.teamId(), p.clusterId(), p.kind(), p.pattern()), null);
            }

            @Override
            public void replay(AddPattern p) {
                service.addPattern(p.teamId(), new PatternRequest(p.clusterId(), p.kind(), p.pattern()));
            }
        };
    }

    @Bean
    GatedOperation<RemovePattern> teamPatternRemoveOperation(TeamService service) {
        return new AccessOperation<>("team.pattern.remove", RemovePattern.class) {
            @Override
            public Set<Trait> traits(RemovePattern p) {
                return access(approvers.armed());
            }

            @Override
            public String summary(RemovePattern p) {
                return "Take the pattern " + pattern(p).getPattern() + " from team "
                        + team(p.teamId()).getName();
            }

            @Override
            public List<DisplayRow> display(RemovePattern p) {
                TeamPatternEntity pattern = pattern(p);
                return List.of(
                        DisplayRow.of("Team", team(p.teamId()).getName()),
                        DisplayRow.of("Kind", pattern.getKind()),
                        new DisplayRow(LABEL_PATTERN, pattern.getPattern(), null),
                        DisplayRow.of("Cluster", clusterLabel(pattern.getClusterId())));
            }

            @Override
            public Effect estimate(RemovePattern p) {
                return new Effect(
                        1, "pattern", etag(p.teamId(), p.patternId(), pattern(p).getPattern()), null);
            }

            @Override
            public void replay(RemovePattern p) {
                service.removePattern(p.teamId(), p.patternId());
            }
        };
    }

    @Bean
    GatedOperation<AddMember> teamMemberAddOperation(TeamService service) {
        return new AccessOperation<>("team.member.add", AddMember.class) {
            @Override
            public Set<Trait> traits(AddMember p) {
                return access(approvers.armed());
            }

            @Override
            public String summary(AddMember p) {
                return "Add " + principal(p) + " to team " + team(p.teamId()).getName() + " as " + role(p.roleId());
            }

            @Override
            public List<DisplayRow> display(AddMember p) {
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of("Team", team(p.teamId()).getName()));
                rows.add(DisplayRow.of("Member", principal(p)));
                rows.add(DisplayRow.of("Role", role(p.roleId())));
                rows.addAll(words.permissionRows(List.of(), words.permissions(p.roleId())));
                return rows;
            }

            @Override
            public Effect estimate(AddMember p) {
                return new Effect(
                        1,
                        UNIT_MEMBER,
                        etag(
                                p.teamId(),
                                p.principalType(),
                                p.userId(),
                                p.providerId(),
                                p.groupName(),
                                p.roleId(),
                                states.role(p.roleId())),
                        endsSessions(p.roleId(), p.principalType() == PrincipalType.USER ? "their" : "the group's"));
            }

            @Override
            public void replay(AddMember p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<ChangeMemberRole> teamMemberRoleOperation(TeamService service) {
        return new AccessOperation<>("team.member.role", ChangeMemberRole.class) {
            @Override
            public Set<Trait> traits(ChangeMemberRole p) {
                return access(approvers.armed());
            }

            @Override
            public String summary(ChangeMemberRole p) {
                return "Make " + words.member(member(p.teamId(), p.memberId())) + " " + role(p.roleId()) + " in team "
                        + team(p.teamId()).getName();
            }

            @Override
            public List<DisplayRow> display(ChangeMemberRole p) {
                TeamMemberEntity member = member(p.teamId(), p.memberId());
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of("Team", team(p.teamId()).getName()));
                rows.add(DisplayRow.of("Member", words.member(member)));
                ChangedRows.add(rows, "Role", role(member.getRoleId()), role(p.roleId()));
                rows.addAll(words.permissionRows(words.permissions(member.getRoleId()), words.permissions(p.roleId())));
                return rows;
            }

            @Override
            public Effect estimate(ChangeMemberRole p) {
                return new Effect(
                        1,
                        UNIT_MEMBER,
                        states.member(p.teamId(), p.memberId(), p.roleId()),
                        endsSessions(
                                p.roleId(),
                                member(p.teamId(), p.memberId()).getUserId() != null ? "their" : "the group's"));
            }

            @Override
            public void replay(ChangeMemberRole p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<RemoveMember> teamMemberRemoveOperation(TeamService service) {
        return new AccessOperation<>("team.member.remove", RemoveMember.class) {
            @Override
            public Set<Trait> traits(RemoveMember p) {
                return access(approvers.armed());
            }

            @Override
            public String summary(RemoveMember p) {
                return "Remove " + words.member(member(p.teamId(), p.memberId())) + " from team "
                        + team(p.teamId()).getName();
            }

            @Override
            public List<DisplayRow> display(RemoveMember p) {
                TeamMemberEntity member = member(p.teamId(), p.memberId());
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of("Team", team(p.teamId()).getName()));
                rows.add(new DisplayRow("Member", words.member(member), null));
                rows.add(new DisplayRow("Role", role(member.getRoleId()), null));
                rows.addAll(words.permissionRows(words.permissions(member.getRoleId()), List.of()));
                return rows;
            }

            @Override
            public Effect estimate(RemoveMember p) {
                return new Effect(1, UNIT_MEMBER, states.member(p.teamId(), p.memberId(), null), null);
            }

            @Override
            public void replay(RemoveMember p) {
                service.replay(p);
            }
        };
    }

    private TeamEntity team(UUID teamId) {
        return teams.findById(teamId).orElseThrow(() -> new NotFoundException("team", teamId));
    }

    private TeamMemberEntity member(UUID teamId, UUID memberId) {
        return members.findByIdAndTeamId(memberId, teamId)
                .orElseThrow(() -> new NotFoundException("team member", memberId));
    }

    private TeamPatternEntity pattern(RemovePattern p) {
        return patterns.findByIdAndTeamId(p.patternId(), p.teamId())
                .orElseThrow(() -> new NotFoundException("team pattern", p.patternId()));
    }

    private String role(UUID roleId) {
        return words.roleName(roleId);
    }

    private String principal(AddMember p) {
        return p.principalType() == PrincipalType.USER
                ? words.user(p.userId())
                : AccessWords.group(p.providerId(), p.groupName());
    }

    /** What a role that needs a second factor does to whoever gets it, or {@code null}. */
    private String endsSessions(UUID roleId, String whose) {
        return words.role(roleId).isRequiresMfa()
                ? "The role needs a second factor, so " + whose + " sessions end and they sign in again."
                : null;
    }

    private static String joined(Stream<String> names) {
        String all = names.sorted().collect(Collectors.joining(", "));
        return all.isEmpty() ? "none" : all;
    }

    record MemberAddInput(
            @Schema(requiredMode = REQUIRED, description = TEAM_ID)
            UUID teamId,

            @Schema(requiredMode = REQUIRED, description = "USER needs userId. GROUP needs providerId and groupName.")
            PrincipalType principalType,

            UUID userId,
            String providerId,
            String groupName,

            @Schema(requiredMode = REQUIRED, description = ROLE_ID)
            UUID roleId) {}

    record MemberRoleInput(
            @Schema(requiredMode = REQUIRED, description = TEAM_ID)
            UUID teamId,

            @Schema(requiredMode = REQUIRED, description = MEMBER_ID)
            UUID memberId,

            @Schema(requiredMode = REQUIRED, description = ROLE_ID)
            UUID roleId) {}

    record MemberRemoveInput(
            @Schema(requiredMode = REQUIRED, description = TEAM_ID)
            UUID teamId,

            @Schema(requiredMode = REQUIRED, description = MEMBER_ID)
            UUID memberId) {}

    @Bean
    PublishedOperation<MemberAddInput, AddMember> publishedTeamMemberAdd(TeamService service) {
        return new PublishedDeclaration<>(
                AddMember.class,
                MemberAddInput.class,
                "Adds a user or a directory group to a team, with a role in it.",
                i -> service.planAddMember(
                        i.teamId(),
                        new MemberRequest(i.principalType(), i.userId(), i.providerId(), i.groupName(), i.roleId())));
    }

    @Bean
    PublishedOperation<MemberRoleInput, ChangeMemberRole> publishedTeamMemberRole(TeamService service) {
        return new PublishedDeclaration<>(
                ChangeMemberRole.class,
                MemberRoleInput.class,
                "Changes the role a member has in a team.",
                i -> service.planChangeMemberRole(i.teamId(), i.memberId(), i.roleId()));
    }

    @Bean
    PublishedOperation<MemberRemoveInput, RemoveMember> publishedTeamMemberRemove(TeamService service) {
        return new PublishedDeclaration<>(
                RemoveMember.class,
                MemberRemoveInput.class,
                "Removes a member from a team.",
                i -> service.planRemoveMember(i.teamId(), i.memberId()));
    }

    /** The cluster's name for an approver to read, or its id when it no longer exists. */
    private String clusterLabel(UUID clusterId) {
        String name = clusters.clusterName(clusterId);
        return name != null ? name : clusterId.toString();
    }
}
