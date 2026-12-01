import { Card } from "../../ui";
import { PageHeader } from "./PageHeader";

/** Team settings (dashboard spec §15), built in step 10. */
export function TeamSettings() {
  return (
    <>
      <PageHeader title="Team settings" description="Team members, their roles, and the activity log." />
      <Card title="Not built yet" description="This page is built in step 10 of the admin UI build plan." />
    </>
  );
}
