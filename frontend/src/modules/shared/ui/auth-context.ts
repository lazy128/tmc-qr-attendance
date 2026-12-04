import { createContext, useContext } from "react";
import type { Account } from "../workflow";

export type Authentication = {
  account: Account | null;
  setAccount: (account: Account | null) => void;
  loading: boolean;
  failure: string;
  refresh: () => void;
};

export const AuthContext = createContext<Authentication | null>(null);

export function useAuth() {
  const value = useContext(AuthContext);
  if (!value) throw new Error("AuthProvider is required");
  return value;
}
