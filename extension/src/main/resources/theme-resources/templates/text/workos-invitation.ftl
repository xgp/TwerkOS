<#ftl output_format="plainText">
<#if inviterName??>${msg("workosInvitationBodyInviter", target, inviterName)}<#else>${msg("workosInvitationBody", target)}</#if>

${msg("workosInvitationAccept")}: ${link}

${msg("workosInvitationExpiry", expires)}
