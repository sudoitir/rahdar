package io.github.sudoitir.rahdar.feature.alerting;

/** How much a channel is told about an approval request. */
public enum ApprovalNoticeContent {
    /** What is asked, by whom, where and until when. Never a parameter. */
    SUMMARY,
    /** That there is a request and what became of it, with the link. It names no resource, cluster or person. */
    MINIMAL
}
