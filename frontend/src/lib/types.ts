/** Mirrors the backend DTOs (Java records). Dates are ISO strings: "2026-11-05", times "06:00:00". */

export type Role = "OWNER" | "COACH";
export type Level = "BEGINNER" | "INTERMEDIATE" | "ADVANCED" | "TOURNAMENT";
export type Gender = "MALE" | "FEMALE" | "OTHER";
/** LEFT: the player has left the academy, so nothing is due. */
export type FeeStatus = "PAID" | "DUE" | "LEFT";
/** ONLINE: paid through the payment gateway and recorded automatically. */
export type PaymentMode = "UPI" | "CASH" | "ONLINE";
export type AttendanceStatus = "PRESENT" | "ABSENT";
export type Skill = "FOOTWORK" | "SMASH" | "DEFENCE" | "NET_PLAY" | "STAMINA";
export type ProductCategory = "RACKETS" | "SHUTTLECOCKS" | "SHOES" | "GRIPS" | "BAGS" | "JERSEYS";
export type AdPlacement = "HERO" | "INLINE" | "STRIP";
export type SlotStatus = "DONE" | "LIVE" | "UPCOMING";

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface User {
  id: number;
  name: string;
  displayName: string;
  role: Role;
  initials: string;
}

export interface LoginResult {
  mustChangePin: boolean;
  user: User;
}

export interface PublicConfig {
  academyName: string;
  shortName: string;
  whatsappNumber: string;
  today: string;
}

export interface PlayerRef {
  id: number;
  code: string;
  name: string;
  initials: string;
  photoUrl: string | null;
  level: Level;
}

export interface PlanRef {
  id: number;
  name: string;
  periodMonths: number;
}

export interface CourtRef {
  id: number;
  name: string;
  surfaceType: string;
}

export interface PlayerSummary {
  id: number;
  code: string;
  name: string;
  initials: string;
  photoUrl: string | null;
  age: number;
  gender: Gender;
  level: Level;
  batch: { id: number; name: string };
  court: CourtRef;
  feeStatus: FeeStatus;
}

export interface PlayerDetail {
  id: number;
  code: string;
  name: string;
  initials: string;
  photoUrl: string | null;
  dob: string;
  age: number;
  gender: Gender;
  bloodGroup: string | null;
  address: string | null;
  level: Level;
  feeStatus: FeeStatus;
  contact: PlayerContact;
  joinDate: string;
  batch: { id: number; name: string; startTime: string; endTime: string };
  court: CourtRef;
  coach: { id: number; name: string; title: string | null; initials: string };
  plan: PlanRef;
  membership: Membership;
  siblingGroupId: string | null;
  siblings: PlayerRef[];
  active: boolean;
  /** Nothing on record yet (no payments, attendance or payment reports), so the owner may delete them. */
  deletable: boolean;
}

/** Who manages a player's account: the player themselves (18 and over), or a parent or guardian. */
export type ContactRelation = "SELF" | "PARENT" | "GUARDIAN";

/** The player's contact. Their mobile number is the family-app sign-in; for SELF, name is the player's own. */
export interface PlayerContact {
  relation: ContactRelation;
  name: string;
  mobile: string;
}

export interface PlayerInput {
  name: string;
  dob: string;
  gender: Gender;
  contactRelation: ContactRelation;
  /** Required for a parent or guardian; the server ignores it for SELF. */
  contactName?: string;
  contactMobile: string;
  bloodGroup?: string;
  address?: string;
  level: Level;
  batchId: number;
  courtId: number;
  feePlanId: number;
  /** First time on a members-only plan: true if the membership fee was already paid, false if it is due now. */
  membershipPaid?: boolean;
  joinDate?: string;
  siblingOfPlayerId?: number;
}

export interface PlayerAttendance {
  from: string;
  to: string;
  days: { date: string; status: AttendanceStatus }[];
  present: number;
  absent: number;
  pct: number;
}

export interface Progress {
  current: Level;
  history: { level: Level; achievedOn: string }[];
  skills: { skill: Skill; score: number; updatedOn: string }[];
}

/** A training batch. It can use every court: each player has their own court. */
export interface Batch {
  id: number;
  name: string;
  coach: { id: number; name: string; title: string | null; initials: string };
  startTime: string;
  endTime: string;
  days: string[];
  playerCount: number;
  active: boolean;
}

export type DayOfWeek = "MONDAY" | "TUESDAY" | "WEDNESDAY" | "THURSDAY" | "FRIDAY" | "SATURDAY" | "SUNDAY";

export interface BatchInput {
  name: string;
  coachId: number;
  startTime: string;
  endTime: string;
  days: DayOfWeek[];
  active: boolean;
}

export interface CourtAdmin {
  id: number;
  name: string;
  surfaceType: string;
  active: boolean;
  /** Current players who train on this court. */
  activePlayers: number;
}

export interface CoachAdmin {
  id: number;
  name: string;
  title: string | null;
  mobile: string | null;
  initials: string;
  active: boolean;
  activeBatches: number;
}

export interface Staff {
  id: number;
  name: string;
  mobile: string;
  role: Role;
  initials: string;
  coachId: number | null;
  coachName: string | null;
  active: boolean;
  mustChangePin: boolean;
  createdAt: string;
}

export interface StaffWithPin {
  staff: Staff;
  temporaryPin: string;
}

/** Whether the player's contact number can sign in to the family app (owner only). */
export interface FamilyLogin {
  mobile: string;
  holderName: string;
  relation: ContactRelation;
  hasPin: boolean;
  /** A one-time PIN was issued and hasn't been replaced yet. */
  mustChangePin: boolean;
  lastLoginAt: string | null;
}

export interface IssuedFamilyPin {
  login: FamilyLogin;
  temporaryPin: string;
}

export interface WhatsAppStatus {
  provider: string;
  live: boolean;
  templateName: string;
  templateLanguage: string;
  issues: string[];
}

export interface WhatsAppTestResult {
  ok: boolean;
  provider: string;
  messageId: string | null;
  error: string | null;
  preview: string;
}

export interface ProductInput {
  brand: string;
  category: ProductCategory;
  name: string;
  description?: string;
  price: number;
  mrp: number;
  rating?: number | null;
  reviewCount: number;
  stock?: number | null;
  tagLabel?: string;
  images: string[];
  specs: { label: string; value: string }[];
  variants: { group: string; value: string }[];
  advertised: boolean;
  adPlacement?: AdPlacement | null;
  adHeadline?: string;
  adHighlight?: string;
  adCopy?: string;
  adImage?: string;
}

export interface AttendanceSheet {
  date: string;
  batch: Batch;
  entries: { player: PlayerRef; status: AttendanceStatus | null }[];
  present: number;
  absent: number;
  unmarked: number;
}

export interface FeePlan {
  id: number;
  name: string;
  levelLabel: string;
  price: number | null;
  periodMonths: number;
  sessionsPerWeek: number;
  perks: string[];
  mostPopular: boolean;
  /** Only members (adults who paid the one-time membership fee) can be on this plan. */
  membersOnly: boolean;
  playerCount: number;
}

export interface FeePlanInput {
  name: string;
  levelLabel: string;
  price: number;
  periodMonths: number;
  sessionsPerWeek: number;
  perks: string[];
  mostPopular: boolean;
  membersOnly: boolean;
}

export interface Policy {
  registrationFee: number;
  /** One-time, lifetime fee for joining a members-only plan. */
  membershipFee: number;
  siblingDiscount2ndPct: number;
  siblingDiscount3rdPct: number;
  lateFeeAfterDay: number;
  lateFeeBase: number;
  lateFeePerDay: number;
  lateFeeMax: number;
  effectiveFrom: string;
}

export type PolicyInput = Omit<Policy, "effectiveFrom">;

export interface PolicyView {
  current: Policy;
  pending: Policy | null;
}

/** FEE pays a fee period; MEMBERSHIP pays the one-time membership fee and covers no period. */
export type PaymentKind = "FEE" | "MEMBERSHIP";

/** Lifetime membership: NONE until a members-only plan, then DUE or PAID for life. */
export type Membership = "NONE" | "DUE" | "PAID";

export interface Payment {
  id: number;
  receiptNo: string;
  kind: PaymentKind;
  player: PlayerRef;
  plan: PlanRef;
  planAmount: number;
  siblingDiscount: number;
  lateFee: number;
  registrationFee: number;
  membershipFee: number;
  adjustment: number;
  amount: number;
  mode: PaymentMode;
  paidOn: string;
  /** Null for a MEMBERSHIP payment. */
  periodFrom: string | null;
  periodTo: string | null;
  note: string | null;
  voided: boolean;
  voidedAt: string | null;
  voidReason: string | null;
}

/** A family's UPI payment from the family app, waiting for (or decided by) the owner. */
export type PaymentReportStatus = "PENDING" | "CONFIRMED" | "REJECTED";

export interface PaymentReport {
  id: number;
  /** The full UPI reference for the owner; only its last 4 characters for families. */
  utr: string;
  amount: number;
  paidOn: string;
  status: PaymentReportStatus;
  reportedAt: string;
  reviewedBy: string | null;
  reviewedAt: string | null;
  rejectReason: string | null;
  holderName: string | null;
  holderMobile: string | null;
  feesTotal: number;
  items: { kind: PaymentKind; player: PlayerRef; periodFrom: string | null; amount: number; receiptNo: string | null }[];
}

export interface Quote {
  player: PlayerRef;
  plan: PlanRef;
  periodFrom: string;
  periodTo: string;
  planAmount: number;
  siblingRank: number;
  siblingDiscountPct: number;
  siblingDiscount: number;
  lateFee: number;
  registrationFee: number;
  total: number;
}

/** A fee period due (kind FEE), or the one-time membership fee (kind MEMBERSHIP: no period or breakdown). */
export interface Due {
  kind: PaymentKind;
  player: PlayerRef;
  batchName: string;
  plan: PlanRef;
  periodFrom?: string;
  periodTo?: string;
  daysOverdue: number;
  planAmount?: number;
  siblingDiscount?: number;
  lateFee?: number;
  registrationFee?: number;
  amount: number;
}

export interface PaymentsSummary {
  month: string;
  collected: number;
  paymentCount: number;
  upiAmount: number;
  upiPct: number;
  pending: number;
  dueCount: number;
}

export interface Receipt {
  receiptNo: string;
  kind: PaymentKind;
  issuedOn: string;
  academyName: string;
  academyAddress: string;
  academyPhone: string;
  playerCode: string;
  playerName: string;
  /** "Received with thanks from": the player's contact (the player themselves for adults). */
  receivedFrom: string;
  batchName: string;
  planName: string;
  periodFrom: string | null;
  periodTo: string | null;
  lines: { label: string; amount: number }[];
  total: number;
  totalInWords: string;
  mode: PaymentMode;
  recordedBy: string | null;
  note: string | null;
  voided: boolean;
  voidedAt: string | null;
  voidReason: string | null;
}

export interface DashboardSummary {
  date: string;
  activePlayers: number;
  newThisMonth: number;
  presentToday: number;
  markedToday: number;
  attendancePct: number;
  collectedThisMonth: number | null;
  paymentsThisMonth: number | null;
  pendingDues: number | null;
  duePlayers: number | null;
}

/** One batch running today, in time order, with its players split by court. */
export interface TodaySlot {
  batchId: number;
  batchName: string;
  startTime: string;
  endTime: string;
  status: SlotStatus;
  coachName: string;
  playerCount: number;
  courts: { court: CourtRef; players: number }[];
}

export interface Product {
  id: number;
  brand: string;
  category: ProductCategory;
  name: string;
  description: string | null;
  price: number;
  mrp: number;
  discountPct: number;
  savings: number;
  rating: number | null;
  reviewCount: number;
  stock: number | null;
  tagLabel: string | null;
  images: string[];
  specs: { label: string; value: string }[];
  variants: { name: string; values: string[] }[];
  ad: {
    placement: AdPlacement;
    headline: string | null;
    highlight: string | null;
    copy: string | null;
    image: string | null;
  } | null;
  active: boolean;
}

export interface ReminderRun {
  month: string;
  eligible: number;
  sent: number;
  failed: number;
  alreadySent: number;
}

/** delivered: accepted by Meta. undelivered: failed, or only recorded while WhatsApp wasn't connected. */
export interface ReminderStatus {
  month: string;
  sent: number;
  failed: number;
  delivered: number;
  undelivered: number;
}

export interface ApiErrorBody {
  status: number;
  code: string;
  message: string;
  fieldErrors?: { field: string; message: string }[];
}
