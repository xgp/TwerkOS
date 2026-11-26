<html>
<body>
<p><#if inviterName??>${kcSanitize(msg("workosInvitationBodyInviter", target, inviterName))?no_esc}<#else>${kcSanitize(msg("workosInvitationBody", target))?no_esc}</#if></p>
<p><a href="${link}">${msg("workosInvitationAccept")}</a></p>
<p>${msg("workosInvitationExpiry", expires)}</p>
</body>
</html>
