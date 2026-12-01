import { useLocation } from "react-router";
import type { NavItem } from "../nav";
import { Can } from "../permissions";
import { Button, Card } from "../../ui";
import { PageHeader } from "./PageHeader";

/** A P1 page whose content comes in a later step; it shows the title, the gated action and the step. */
export function Placeholder({ item }: { item: NavItem }) {
  const { pathname } = useLocation();
  const sub = item.children?.find((c) => pathname.endsWith(`/${c.path}`));
  return (
    <>
      <PageHeader
        title={sub && sub.path !== item.path ? `${item.label}: ${sub.label}` : item.label}
        description={item.description}
        actions={
          item.action && (
            <Can permission={item.action.permission}>
              <Button variant="primary" disabled title={`Built in step ${item.step}`}>
                {item.action.label}
              </Button>
            </Can>
          )
        }
      />
      <Card title="Not built yet" description={`This page is built in step ${item.step} of the admin UI build plan.`} />
    </>
  );
}
