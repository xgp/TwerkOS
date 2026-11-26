<#ftl output_format="plainText">
<#if link??>${msg("workosPasswordResetBodyLink", link, minutes)}<#else>${msg("workosPasswordResetBodyToken", token, minutes)}</#if>
