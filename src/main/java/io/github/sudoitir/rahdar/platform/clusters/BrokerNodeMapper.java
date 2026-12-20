package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.CentralMapperConfig;
import io.github.sudoitir.rahdar.platform.broker.NodeEndpoint;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeEntity;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/** {@link BrokerNodeEntity} → {@link NodeEndpoint} (ADR-0014). */
@Mapper(config = CentralMapperConfig.class, uses = NodeManageability.class)
public interface BrokerNodeMapper {

    @Mapping(target = "active", expression = "java(Boolean.TRUE.equals(entity.getActive()))")
    @Mapping(target = "manageable", source = "entity", qualifiedByName = NodeManageability.NAME)
    NodeEndpoint toEndpoint(ClusterNode entity);

    List<NodeEndpoint> toEndpoints(List<? extends ClusterNode> nodes);
}
