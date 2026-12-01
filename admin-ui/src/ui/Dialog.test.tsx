import { describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { FormDialog, FormError } from "./Dialog";
import { TextField } from "./Field";
import { ConfirmDialog } from "./ConfirmDialog";

describe("FormDialog", () => {
  function setup(onSave = vi.fn(async () => {})) {
    const onOpenChange = vi.fn();
    render(
      <FormDialog open onOpenChange={onOpenChange} title="Edit" initial={{ name: "Acme" }} onSave={onSave}>
        {(d, set, errors) => <TextField label="Name" value={d.name} error={errors.name} onChange={(e) => set({ name: e.target.value })} />}
      </FormDialog>,
    );
    return { onSave, onOpenChange, save: () => screen.getByRole("button", { name: "Save changes" }) };
  }

  it("keeps Save disabled until something changes, and again when changed back", () => {
    const { save } = setup();
    expect(save()).toHaveProperty("disabled", true);
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Acme Inc" } });
    expect(save()).toHaveProperty("disabled", false);
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Acme" } });
    expect(save()).toHaveProperty("disabled", true);
  });

  it("saves the draft and closes", async () => {
    const { save, onSave, onOpenChange } = setup();
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Globex" } });
    fireEvent.click(save());
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(onSave).toHaveBeenCalledWith({ name: "Globex" });
  });

  it("shows a server's field error under the field and stays open", async () => {
    const { save, onOpenChange } = setup(vi.fn(async () => { throw new FormError("Invalid", { name: "Name is taken" }); }));
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Globex" } });
    fireEvent.click(save());
    expect(await screen.findByText("Name is taken")).toBeTruthy();
    expect(screen.getByLabelText("Name").getAttribute("aria-invalid")).toBe("true");
    expect(onOpenChange).not.toHaveBeenCalledWith(false);
  });
});

describe("ConfirmDialog", () => {
  it("enables the destructive button only when the phrase is typed exactly", async () => {
    const onConfirm = vi.fn();
    render(
      <ConfirmDialog open onOpenChange={() => {}} title="Delete" consequence="Gone." confirmLabel="Delete organization" phrase="DELETE ORGANIZATION" onConfirm={onConfirm} />,
    );
    const button = screen.getByRole("button", { name: "Delete organization" });
    expect(button).toHaveProperty("disabled", true);
    fireEvent.change(screen.getByTestId("confirm-phrase"), { target: { value: "delete organization" } });
    expect(button).toHaveProperty("disabled", true);
    fireEvent.change(screen.getByTestId("confirm-phrase"), { target: { value: "DELETE ORGANIZATION" } });
    expect(button).toHaveProperty("disabled", false);
    fireEvent.click(button);
    await waitFor(() => expect(onConfirm).toHaveBeenCalled());
  });

  it("is a plain confirmation without a phrase", () => {
    render(<ConfirmDialog open onOpenChange={() => {}} title="Revoke" consequence="The invitation stops working." confirmLabel="Revoke" destructive={false} onConfirm={() => {}} />);
    expect(screen.getByRole("button", { name: "Revoke" })).toHaveProperty("disabled", false);
  });
});
