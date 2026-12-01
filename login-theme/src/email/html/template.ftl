<#-- Copied from Auth.it (auth.it/apps/keycloak-theme/src/email/html/template.ftl); owned here (keycloakify own). -->
<#--
  This file has been claimed for ownership from @keycloakify/email-native version 260007.0.0.
  To relinquish ownership and restore this file to its original content, run the following command:
  
  $ npx keycloakify own --path "email/html/template.ftl" --revert
-->
  <#assign branding=branding!{}>
    <#macro emailLayout>
      <html>

      <body style="background-color:#${branding.pageBackgroundLight!"f2f2f2"};font-family:-apple-system,BlinkMacSystemFont,&#x22;Segoe UI&#x22;,Roboto,&#x22;Helvetica Neue&#x22;,Ubuntu,sans-serif;color:${branding.textColorLight!"#3C474E"}">
        <style>
        a {
          color: #${branding.buttonTextLight!"#3fa1e3"};
          padding: 8px 16px;
          font-size: 14px;
          line-height: 20px;
          font-weight: 500;
          text-decoration: none;
          border-radius: ${branding.borderRadius!"0.375rem"};
          background-color: #${branding.buttonBackgroundLight!"#0284c7"};
        }
        </style>
        <div style="table-layout:fixed;width:100%;padding-top:30px;">
          <div style="margin:0 auto;max-width:600px"><span>
              <!--[if mso]
><table align="center" width="600" style="border-spacing: 0; width:600px;" role="presentation"><tr><td><![endif]
-->
            </span>
            <table align="center" width="100%" role="presentation" cellspacing="0" cellpadding="0" border="${branding.borderRadius!"0.375rem"}" style="max-width:576px;background-color:#${branding.containerBackgroundLight!"ffffff"};border-radius:${branding.borderRadius!"0.375rem"};color:#${branding.textColorLight!"3c474e"};margin:0 auto;margin-bottom:64px;padding:20px 0 48px;width:100%;box-shadow: 0 0 #0000, 0 0 #0000, 0 1px 3px 0 rgb(0 0 0 / 0.1), 0 1px 2px -1px rgb(0 0 0 / 0.1);" id="emailContainer">
              <tbody>
                <tr style="width:100%">
                  <td align="center">
                    <table align="center" width="100%" style="padding:0 48px" border="0" cellpadding="0" cellspacing="0" role="presentation" style="color:#${branding.textColorLight!"3c474e"};">
                      <tbody>
                        <tr>
                          <td style="color:#${branding.textColorLight!"3c474e"};">
                            <img alt="Logo" src="cid:logoLight" width="300" height="auto" style="border:none;display:block;outline:none;text-decoration:none;max-height:140px;margin:0 auto;margin-bottom:24px;object-fit:contain">
                            <#nested>
                              <p style="font-size:14px;line-height:24px;margin:16px 0;text-align:center;opacity:0.8;padding-top:24px;margin-top:24px;border-top:solid 1px #${branding.outlineColorLight!"a0adb6"};color:#${branding.textColorLight!"3c474e"};">
                                ${branding.footerEmailLine1!""}
                                <br />
                                ${branding.footerEmailLine2!""}
                              </p>
                          </td>
                        </tr>
                      </tbody>
                    </table>
                  </td>
                </tr>
              </tbody>
            </table><span>
              <!--[if mso]
></td></tr></table><![endif]
-->
            </span>
          </div>
        </div>
      </body>

      </html>
    </#macro>
    <!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.0 Transitional//EN" "http://www.w3.org/TR/xhtml1/DTD/xhtml1-transitional.dtd">