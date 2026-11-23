# PCSO FAS Train-the-Trainer Manual (MP 23-18)

How PCSO's own trainers, the rollout team members and their alternates (TOR 29.5), are prepared to teach the
Financial Accounting System and to support their colleagues after go-live. Once qualified, they run the courses of
the [trainer manual](trainer-manual.md) at every site.

## 1. Who becomes a trainer

- Each site and each main office (Accounting, Treasury, Budget, Procurement, Supply, Property, Billing, ICT) nominates
  at least one trainer and one alternate.
- A trainer already does the work they will teach. An accountant teaches journals, and a cashier teaches collections.
- ICT nominates trainers for the administration and operations courses (X1, X2).

## 2. The programme

The programme is held in month 7 of the schedule, before the rollout (TOR 25.01, 29.5).

| Stage | Content | Length |
|---|---|---|
| 1. Learn the system | Take every course of the trainer's area, as a learner, from the supplier's trainers | 3–5 days |
| 2. Know it deeply | Work through every task of the user manual chapters of the area on their own, including the refusals: wrong period, budget exceeded, self-approval, cancellation of a paid document | 2 days |
| 3. Learn to teach it | The method of §3, then each trainee teaches one session to the group and is coached | 2 days |
| 4. Run the environment | Prepare sign-ins and exercise data, reset the environment, print the materials (§4) | 0.5 day |
| 5. Qualify | Teach one full course to real learners with a supplier trainer observing (§5) | 0.5–1 day |

## 3. Teaching method

1. **Start from the work.** Open with the paper or the step the learners know today, then show where it happens in
   the FAS.
2. **Demonstrate once, slowly.** Say what you click and why: "I submit; now it goes to the Chief Accountant; I cannot
   approve it myself."
3. **Let them do it.** Walk the room. Help by asking questions ("What does the message say?") rather than taking the
   mouse.
4. **Show the controls on purpose.** Let a learner try something the system refuses, and read the message together.
   Learners trust the controls once they have seen them work.
5. **Check the result.** Every exercise has an expected result (trainer manual §3). Look at it on the learner's
   screen before moving on.
6. **Close the loop.** End each session by asking each learner to say one thing they will do differently at work.

Common difficulties and how to handle them:

| Situation | What to do |
|---|---|
| A learner is not sure what a status means | Open **Show history** on the document. The stages are in user manual chapter 1 |
| "The system lets me do X, but our office doesn't" | The setting or workflow may not reflect the office's practice. Write it down for the process owner. Do not change settings in class |
| A menu item is missing | The training account lacks the role. Fix the account before the next session |
| An unexpected error | Note the reference shown, the time and the steps, and report it as a defect (test plan §7) |
| Mixed speeds in the room | Pair a fast learner with a slower one, as maker and checker |

## 4. Running the training environment

- Know the environment of trainer manual §4: what data it holds, the sign-ins, and how it is reset.
- Before each course:
  - **reset the data** from the prepared backup;
  - **check the sign-ins** of every learner, and that maker and checker are different people;
  - **check that the exercise data exists:** a supplier with an accepted delivery, a low budget line, an open order of
    payment and so on;
  - **print** the attendance sheet, the exercise sheets and the evaluation forms.
- After each course, collect and file the records (trainer manual §7).
- Never create real records in the training environment, and never use the production system for an exercise.

## 5. Qualifying as a trainer

A trainee qualifies when a supplier trainer has observed them teach a full course and confirms that they:
- covered every objective of the course;
- did every exercise with every learner, and checked each result;
- explained the controls correctly: who approves, why a refusal happens and what to do about it;
- answered questions from the user manual, or wrote down the ones they could not answer and followed them up;
- kept the records.

The observation is recorded with the trainee, course, date, observer, result and points to improve. An alternate
qualifies the same way.

## 6. After go-live: trainers as first-line support

During the parallel run and the first months of production, trainers are their offices' first point of help:
- **"How do I…?"** Answer from the user manual, and show the learner on their own screen.
- **"It refused me."** Read the message with the user. Most refusals are controls: a closed period, the budget,
  segregation of duties, a missing setting.
- **A real defect or a missing setting.** Report it to the FAS helpdesk with the steps, the time and the reference shown
  on screen.
- **New staff.** New staff take the Foundation course and their role courses from the site trainer.

Trainers meet monthly in the first quarter after go-live. They share the questions they met, so the user manual and
the courses can be improved.

## 7. Materials checklist

| Material | Source |
|---|---|
| User manual (by chapter) | [user-manual/](user-manual/README.md) |
| Trainer manual with the session plans | [trainer-manual.md](trainer-manual.md) |
| Exercise sheets with expected results | one per session, written from the session plans |
| Administrator guide, operations manual | `docs/ops/` (for X1 and X2) |
| Attendance sheet, exercise results, evaluation form, parallel-run log | layouts in trainer manual §7 |
| Training environment with sign-ins and data | trainer manual §4 |
