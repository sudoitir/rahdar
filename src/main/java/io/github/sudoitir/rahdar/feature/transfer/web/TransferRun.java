package io.github.sudoitir.rahdar.feature.transfer.web;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferRunView;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferRunView;
import io.swagger.v3.oas.annotations.media.Schema;

/** A run of either engine; {@code engine} says which view it is: RELAY for a queue transfer, LOG for a log copy. */
@Schema(oneOf = {TransferRunView.class, LogTransferRunView.class})
@JsonTypeInfo(use = JsonTypeInfo.Id.NONE)
public sealed interface TransferRun permits TransferRunView, LogTransferRunView {}
