<#-- The IT admin message of a migrated SSO connection (migration plan Phase 6): the text the operator saw and sent, with the branding of the other emails. -->
<#assign bName = (brandingDisplayName!realmName)!"">
<html>
<body style="margin:0;padding:24px;background:#${(branding.pageBackgroundLight)!"f2f2f2"};font-family:-apple-system,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#${(branding.textColorLight)!"3c474e"}">
<div style="max-width:560px;margin:0 auto;background:#${(branding.containerBackgroundLight)!"ffffff"};border-radius:${(branding.containerBorderRadius)!"8px"};padding:32px">
<#if (branding.logoLight)??><p style="text-align:center;margin:0 0 24px"><img src="cid:logoLight" alt="${bName}" style="max-height:48px;max-width:60%"></p></#if>
<pre style="font-family:inherit;white-space:pre-wrap;margin:0">${message}</pre>
<p style="margin-top:32px;font-size:12px;color:#888" data-element="footer">${bName}</p>
</div>
</body>
</html>
