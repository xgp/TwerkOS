<#-- Branding (admin UI §8): the branding attribute's logo (attached inline as cid:logoLight), button colours and radius, and the display name. -->
<#assign bBg = ((branding.buttonBackgroundLight)!"0284c7")>
<#assign bFg = ((branding.buttonTextLight)!"ffffff")>
<#assign bLink = ((branding.linksLight)!"3fa1e3")>
<#assign bRadius = ((branding.borderRadius)!"4px")>
<#assign bName = (brandingDisplayName!realmName)!"">
<html>
<body style="margin:0;padding:24px;background:#${(branding.pageBackgroundLight)!"f2f2f2"};font-family:-apple-system,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#${(branding.textColorLight)!"3c474e"}">
<div style="max-width:480px;margin:0 auto;background:#${(branding.containerBackgroundLight)!"ffffff"};border-radius:${(branding.containerBorderRadius)!"8px"};padding:32px">
<#if (branding.logoLight)??><p style="text-align:center;margin:0 0 24px"><img src="cid:logoLight" alt="${bName}" style="max-height:48px;max-width:60%"></p></#if>
<p><#if inviterName??>${kcSanitize(msg("workosInvitationBodyInviter", target, inviterName))?no_esc}<#else>${kcSanitize(msg("workosInvitationBody", target))?no_esc}</#if></p>
<p><a href="${link}" style="display:inline-block;background:#${bBg};color:#${bFg};border-radius:${bRadius};padding:10px 18px;text-decoration:none;font-weight:600">${msg("workosInvitationAccept")}</a></p>
<p>${msg("workosInvitationExpiry", expires)}</p>
<p style="margin-top:32px;font-size:12px;color:#888" data-element="footer">${bName}</p>
</div>
</body>
</html>
