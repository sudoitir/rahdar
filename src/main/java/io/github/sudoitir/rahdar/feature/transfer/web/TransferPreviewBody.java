package io.github.sudoitir.rahdar.feature.transfer.web;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferPreviewRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferPreviewRequest;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A transfer to preview: a queue transfer between nodes, or a copy on a log. The body that fits the path cluster's
 * system is the one that is accepted, and each is told from the other by the fields only it has.
 */
@Schema(oneOf = {TransferPreviewRequest.class, LogTransferPreviewRequest.class})
@JsonTypeInfo(use = JsonTypeInfo.Id.DEDUCTION)
@JsonSubTypes({@JsonSubTypes.Type(TransferPreviewRequest.class), @JsonSubTypes.Type(LogTransferPreviewRequest.class)})
public sealed interface TransferPreviewBody permits TransferPreviewRequest, LogTransferPreviewRequest {}
