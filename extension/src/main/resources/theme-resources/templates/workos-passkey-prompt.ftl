<#import "template.ftl" as layout>
<@layout.registrationLayout displayInfo=false; section>
  <#if section = "header">
    ${msg("workosPasskeyPromptTitle")}
  <#elseif section = "form">
    <p id="workos-passkey-prompt-text">${msg("workosPasskeyPromptText")}</p>
    <form id="workos-passkey-prompt" class="${properties.kcFormClass!}" action="${url.loginAction}" method="post">
      <button class="${properties.kcButtonClass!} ${properties.kcButtonPrimaryClass!} ${properties.kcButtonBlockClass!}" type="submit" name="choice" value="add" id="workos-passkey-add">${msg("workosPasskeyPromptAdd")}</button>
      <button class="${properties.kcButtonClass!} ${properties.kcButtonDefaultClass!} ${properties.kcButtonBlockClass!}" type="submit" name="choice" value="later" id="workos-passkey-later">${msg("workosPasskeyPromptLater")}</button>
      <button class="${properties.kcButtonClass!} ${properties.kcButtonDefaultClass!} ${properties.kcButtonBlockClass!}" type="submit" name="choice" value="never" id="workos-passkey-never">${msg("workosPasskeyPromptNever")}</button>
    </form>
  </#if>
</@layout.registrationLayout>
