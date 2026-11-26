<html>
<body>
<#if link??>
<p>${kcSanitize(msg("workosPasswordResetBodyLink", link, minutes))?no_esc}</p>
<p><a href="${link}">${msg("workosPasswordResetAction")}</a></p>
<#else>
<p>${kcSanitize(msg("workosPasswordResetBodyToken", token, minutes))?no_esc}</p>
</#if>
</body>
</html>
