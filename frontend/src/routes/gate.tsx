import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/gate")({
  beforeLoad: () => {
    throw redirect({ to: "/employee", replace: true });
  },
});
