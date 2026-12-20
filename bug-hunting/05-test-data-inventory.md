# 05 — Test Data Inventory (BUGHUNTER)

Mọi dữ liệu do audit tạo ra trên stack dev local. **Không tự động xoá.** Không chứa mật khẩu / OTP / token.
Nguồn: `evidence/inventory.jsonl` (ghi khi tạo) + trạng thái hiện tại đọc chỉ-đọc từ database.

Tổng: 19 tài khoản, 14 tài khoản ngân hàng liên kết, 60 giao dịch, 1 posting ledger không có giao dịch Payment.

## Cách nhận diện để dọn dẹp

- `auth_db.accounts`: `full_name LIKE 'BUGHUNTER%'` (email `bughunter_user_*@example.test`, có thể đã đổi email — xem bảng đổi email).
- `payment_db.transactions`: `initiator_account_id` thuộc các tài khoản trên; `idempotency_key LIKE 'BUGHUNTER-%'`; mô tả `BUGHUNTER_%`.
- `payment_db.linked_bank_accounts`, `idempotency_records`; `auth_db.otp_challenges`, `notifications`, `idempotency_records` theo `account_id`.
- `wallet_db.wallets` theo `account_id`; `ledger_entries` / `ledger_postings` theo `transaction_id` của giao dịch BUGHUNTER và posting ở mục cuối.
- BPS (SQLite): `links` / `bank_accounts` / `payments` theo số tài khoản bắt đầu bằng `8` và kết thúc bằng `1` do PoC tạo, `payment_request_id` = id giao dịch nạp.
- Mailpit: email gửi tới `bughunter_user_*@example.test`.
- **Lưu ý:** ví nhận tiền của tài khoản BUGHUNTER có liên kết sổ cái với ví gửi; xoá từng phần sẽ làm lệch ledger — nên dọn bằng cách khôi phục snapshot / dựng lại volume dev, hoặc xoá đồng bộ theo `transaction_id`.

## Tài khoản

| PoC | Nhãn | account_id | Email hiện tại | Email đã xác minh | Ví | Số dư hiện tại |
|---|---|---|---|---|---|---|
| poc01 | BUGHUNTER_USER_B01 | `b503cbd5-bacc-46dc-a8d7-b80c3c118739` | bughunter_user_b01.1220112554@example.test | f | 8313323513 | 2400000.00 |
| poc01 | BUGHUNTER_USER_A01R1 | `f429d9be-284b-4ff5-a16d-0abf5391ff65` | bughunter_user_a01r1.1220112554@example.test | f | 3162842747 | 200000.00 |
| poc01 | BUGHUNTER_USER_A01R2 | `7859fcdf-2abb-4f7e-a339-54b93e6dba7b` | bughunter_user_a01r2.1220112554@example.test | f | 3534182075 | 200000.00 |
| poc01 | BUGHUNTER_USER_A01R3 | `773915d9-16df-48a7-b1bd-8914b3e6a6e4` | bughunter_user_a01r3.1220112554@example.test | f | 5527367773 | 200000.00 |
| poc02 | BUGHUNTER_USER_C02 | `300eef33-c53c-4435-914e-09e8b3413656` | bughunter_user_c02.1220112741@example.test | f | 8727561201 | 0.00 |
| poc02 | BUGHUNTER_USER_D02 | `e6ed1bf6-3254-4efd-bd96-8a022173e0de` | bughunter_user_d02.1220112741@example.test | f | 1603349346 | 250000000.00 |
| poc03 | BUGHUNTER_USER_E03 | `cfcb4940-1c26-486e-8b9d-fdd7b43bcf82` | bughunter_user_e03.1220112846@example.test | f | 7880472610 | 98000.00 |
| poc03 | BUGHUNTER_USER_F03 | `7704be57-162e-4be9-8a07-197b25fb69b6` | bughunter_user_f03.1220112846@example.test | f | 9807026914 | 2000.00 |
| poc04 | BUGHUNTER_USER_G04 | `35431ca3-60c7-41c7-8b05-869892df310c` | bughunter_user_g04.1220112931@example.test | f | 8664079164 | 197000.00 |
| poc04 | BUGHUNTER_USER_H04 | `9a364473-b6d0-400b-a6e5-66d9ba6f6da5` | bughunter_user_h04.1220112931@example.test | f | 5291557765 | 3000.00 |
| poc05 | BUGHUNTER_USER_U05 | `e2e6a1b7-293b-4de4-bc44-b5e5f36f2948` | bughunter_user_u05r5.1220113051@example.test | f | 5696458069 | 0.00 |
| poc06 | BUGHUNTER_USER_S06 | `f718f3c4-e1cf-4d11-b9cc-9c2e5b0ca160` | bughunter_user_s06.1220113144@example.test | f | 4919539415 | 25000000.00 |
| poc06 | BUGHUNTER_USER_R06 | `e81beb6b-52a3-4965-a78b-5feb9724522c` | bughunter_user_r06.1220113144@example.test | f | 7869925528 | 20000000.00 |
| poc07 | BUGHUNTER_USER_I07 | `f0d8e404-3430-4c21-ac17-cc90ed8899c1` | bughunter_user_i07.1220113301@example.test | f | 8140064477 | 100001.00 |
| poc07 | BUGHUNTER_USER_J07 | `e78ffa3b-6312-42d7-8c73-75d127f4dd61` | bughunter_user_j07.1220113301@example.test | f | 6974713273 | 0.00 |
| poc09 | BUGHUNTER_USER_K09 | `dae5d7f3-d7d8-4fd8-9db6-934b6f53ea84` | bughunter_user_k09.1220113457@example.test | f | 9981994943 | 657000.00 |
| poc09 | BUGHUNTER_USER_L09 | `e4c00698-3eda-468c-937b-a8febea902dd` | bughunter_user_l09.1220113457@example.test | f | 6182425640 | 5843000.00 |
| poc11 | BUGHUNTER_USER_M11 | `a95a3c8e-6176-4aed-864a-17959c6eff8e` | bughunter_user_m11.1220113719@example.test | f | 3091086150 | 49000.00 |
| poc11 | BUGHUNTER_USER_N11 | `5d601696-da09-4ef7-9bdc-6739652d7e19` | bughunter_user_n11.1220113719@example.test | f | 4426655682 | 1000.00 |

## Đổi email (PoC05)

| account_id | Email mới |
|---|---|
| `e2e6a1b7-293b-4de4-bc44-b5e5f36f2948` | bughunter_user_u05b.1220113051@example.test |
| `e2e6a1b7-293b-4de4-bc44-b5e5f36f2948` | bughunter_user_u05r0.1220113051@example.test |
| `e2e6a1b7-293b-4de4-bc44-b5e5f36f2948` | bughunter_user_u05r1.1220113051@example.test |
| `e2e6a1b7-293b-4de4-bc44-b5e5f36f2948` | bughunter_user_u05r2.1220113051@example.test |
| `e2e6a1b7-293b-4de4-bc44-b5e5f36f2948` | bughunter_user_u05r3.1220113051@example.test |
| `e2e6a1b7-293b-4de4-bc44-b5e5f36f2948` | bughunter_user_u05r4.1220113051@example.test |
| `e2e6a1b7-293b-4de4-bc44-b5e5f36f2948` | bughunter_user_u05r5.1220113051@example.test |

## Tài khoản ngân hàng liên kết (mô phỏng)

| PoC | linkedBankAccountId | Ngân hàng | Số TK (che) |
|---|---|---|---|
| poc01 | `4a6b06e4-d50f-4db8-bf84-bac0ebaec29b` | VCB | ********8501 |
| poc01 | `4e980c9d-f82d-4faa-8438-3457960d77da` | VCB | ********4771 |
| poc01 | `a47740c1-d667-495c-8f57-4a9205582763` | VCB | ********9221 |
| poc02 | `d21a467d-d10f-4123-b7ff-fbd495dbaae3` | VCB | ********6191 |
| poc02 | `4c87edc3-7e1b-4f2b-a73c-f6fc40b33e49` | VCB | ********7601 |
| poc02 | `c664e4de-f926-4082-acc2-a55e4b4ddf7a` | VCB | ********2191 |
| poc02 | `51326dbb-acc2-4eca-b60f-430635f07a8e` | VCB | ********4751 |
| poc02 | `7436c5b6-30ba-4e65-a133-77d147926ff4` | VCB | ********7581 |
| poc03 | `fd2ae1a7-303d-467b-8103-72857ac8d908` | VCB | ********1621 |
| poc04 | `bee0be47-8ab3-4f71-9eb4-99c4b63a4d61` | VCB | ********3501 |
| poc06 | `6fa3629a-a215-472b-b068-5a73d3070cf4` | VCB | ********4281 |
| poc07 | `d5bbd411-e08f-4837-9a5c-cb5c59aba3a2` | VCB | ********6901 |
| poc09 | `c943ebea-5ea3-4630-9069-4e9bbb1b7e99` | VCB | ********2131 |
| poc11 | `4baef09b-0d7b-43a5-9e10-f07a7c81dc03` | VCB | ********3501 |

## Giao dịch

| PoC | Nhãn | transaction_id | Loại | Số tiền | Trạng thái hiện tại | failure_code |
|---|---|---|---|---|---|---|
| poc01 | BUGHUNTER_DEPOSIT_011 | `995bbe96-2417-4018-aa23-98be0c52a5fa` | DEPOSIT | 1000000 | COMPLETED |  |
| poc01 | BUGHUNTER_TRANSFER_0110 | `aa0a8d90-c464-476d-b74d-9feec84e3e4a` | TRANSFER | 400000 | FAILED | INSUFFICIENT_BALANCE |
| poc01 | BUGHUNTER_TRANSFER_0111 | `d205c916-9d89-4cc2-a258-5d73886fb63b` | TRANSFER | 400000 | COMPLETED |  |
| poc01 | BUGHUNTER_TRANSFER_0112 | `5752fd31-88c5-459d-8f9b-1a38ecc2d6ec` | TRANSFER | 400000 | FAILED | INSUFFICIENT_BALANCE |
| poc01 | BUGHUNTER_TRANSFER_0113 | `0c39d77a-e377-44c5-b220-4022256c1fd1` | TRANSFER | 400000 | COMPLETED |  |
| poc01 | BUGHUNTER_TRANSFER_0114 | `76d81380-6f91-4c43-a276-7af9c72e9e81` | TRANSFER | 400000 | FAILED | INSUFFICIENT_BALANCE |
| poc01 | BUGHUNTER_DEPOSIT_012 | `74869837-ee31-4731-938c-43462c3ca691` | DEPOSIT | 1000000 | COMPLETED |  |
| poc01 | BUGHUNTER_TRANSFER_0120 | `b7a07c1c-19a4-4276-b33c-9f6c5d407f3a` | TRANSFER | 400000 | COMPLETED |  |
| poc01 | BUGHUNTER_TRANSFER_0121 | `b3cde837-313c-4345-9f7c-b00a6bf18590` | TRANSFER | 400000 | COMPLETED |  |
| poc01 | BUGHUNTER_TRANSFER_0122 | `ad9cfc0d-0d97-43e8-9e4e-ea5e4d1e3942` | TRANSFER | 400000 | FAILED | INSUFFICIENT_BALANCE |
| poc01 | BUGHUNTER_TRANSFER_0123 | `8298c61e-48e2-42f0-9639-ade9d03cf7d1` | TRANSFER | 400000 | FAILED | INSUFFICIENT_BALANCE |
| poc01 | BUGHUNTER_TRANSFER_0124 | `611a74f0-3a46-4987-8832-9dc366b5fc54` | TRANSFER | 400000 | FAILED | INSUFFICIENT_BALANCE |
| poc01 | BUGHUNTER_DEPOSIT_013 | `2711bda5-d231-432a-b4a6-19ef6b880e65` | DEPOSIT | 1000000 | COMPLETED |  |
| poc01 | BUGHUNTER_TRANSFER_0130 | `b35f7c0d-1350-48a4-b277-fef0ab4cc4df` | TRANSFER | 400000 | COMPLETED |  |
| poc01 | BUGHUNTER_TRANSFER_0131 | `4afa4240-0383-4870-a0b5-49dcaa11549b` | TRANSFER | 400000 | FAILED | INSUFFICIENT_BALANCE |
| poc01 | BUGHUNTER_TRANSFER_0132 | `e4b7686a-0ab1-43b3-8438-fe2950c961eb` | TRANSFER | 400000 | COMPLETED |  |
| poc01 | BUGHUNTER_TRANSFER_0133 | `b9e93bcc-de3f-42c6-aabb-6e427ddd60a1` | TRANSFER | 400000 | FAILED | INSUFFICIENT_BALANCE |
| poc01 | BUGHUNTER_TRANSFER_0134 | `56068b79-2c7d-4003-8952-33d96786c62f` | TRANSFER | 400000 | FAILED | INSUFFICIENT_BALANCE |
| poc02 | BUGHUNTER_DEPOSIT_020 | `8f4da24e-ce17-4663-85e0-fb53713e38d3` | DEPOSIT | 50000000 | COMPLETED |  |
| poc02 | BUGHUNTER_DEPOSIT_021 | `ecf793db-5536-4d1e-bb0d-ab4284396e11` | DEPOSIT | 50000000 | COMPLETED |  |
| poc02 | BUGHUNTER_DEPOSIT_022 | `bfd1a19b-b6ec-45a4-9c22-72502c7b7365` | DEPOSIT | 50000000 | COMPLETED |  |
| poc02 | BUGHUNTER_DEPOSIT_023 | `4e98840f-a566-4bba-a6b2-1f1edf2f3474` | DEPOSIT | 50000000 | COMPLETED |  |
| poc02 | BUGHUNTER_DEPOSIT_024 | `e88b2589-24ef-41b6-a58f-b749a42ec0f0` | DEPOSIT | 50000000 | COMPLETED |  |
| poc02 | BUGHUNTER_TRANSFER_020 | `ac5a328c-37cb-4473-b72d-095c7d4a70a7` | TRANSFER | 50000000 | COMPLETED |  |
| poc02 | BUGHUNTER_TRANSFER_021 | `4ceadfe0-b85f-4153-b813-25033c3222db` | TRANSFER | 50000000 | COMPLETED |  |
| poc02 | BUGHUNTER_TRANSFER_022 | `63a6acf0-f224-4349-9c6c-2a9f4cefbcb9` | TRANSFER | 50000000 | COMPLETED |  |
| poc02 | BUGHUNTER_TRANSFER_023 | `6fc6115a-f02f-42b4-8ca7-5462aa4e8444` | TRANSFER | 50000000 | COMPLETED |  |
| poc02 | BUGHUNTER_TRANSFER_024 | `2ab81ee8-e0bb-472e-9116-e063cb1c39a9` | TRANSFER | 50000000 | COMPLETED |  |
| poc03 | BUGHUNTER_DEPOSIT_030 | `06cc85a9-3b17-40bb-94bf-0f746e830d60` | DEPOSIT | 100000 | COMPLETED |  |
| poc03 | BUGHUNTER_TRANSFER_031 | `e0c922d9-e8dd-42a9-bd2e-b995733e05cd` | TRANSFER | 2000 | COMPLETED |  |
| poc03 | BUGHUNTER_TRANSFER_032 | `9d6d1571-3c96-4deb-9c36-d136c56ec987` | TRANSFER | 2000 | PENDING_OTP |  |
| poc03 | BUGHUNTER_TRANSFER_033 | `4db19a71-ceac-4eed-a910-004e52999636` | TRANSFER | 2000 | PENDING_OTP |  |
| poc04 | BUGHUNTER_DEPOSIT_040 | `f2ff6fa3-5acd-41c1-9236-d020c66cb6af` | DEPOSIT | 200000 | COMPLETED |  |
| poc04 | BUGHUNTER_TRANSFER_04A0 | `752439ad-b619-4b77-9b42-8a8071cf50df` | TRANSFER | 1000 | COMPLETED |  |
| poc04 | BUGHUNTER_TRANSFER_04A1 | `8bcef9a8-fcc4-4030-a836-43261111f6f7` | TRANSFER | 1000 | COMPLETED |  |
| poc04 | BUGHUNTER_TRANSFER_04A2 | `02ff5333-5609-485b-9753-d9eef5bbb333` | TRANSFER | 1000 | COMPLETED |  |
| poc04 | BUGHUNTER_TRANSFER_04C1 | `90bfa649-6563-4052-9e61-408e766d70ac` | TRANSFER | 1000 | CANCELLED | CANCELLED_BY_USER |
| poc04 | BUGHUNTER_TRANSFER_04C2 | `a0b45f61-ec03-4ede-af28-e8771afec637` | TRANSFER | 1000 | CANCELLED | CANCELLED_BY_USER |
| poc04 | BUGHUNTER_TRANSFER_04D0 | `27c4f3f7-e2e4-4a6f-90ce-ffda32ccbe23` | TRANSFER | 1000 | FAILED | OTP_ATTEMPTS_EXCEEDED |
| poc04 | BUGHUNTER_TRANSFER_04D1 | `243ec988-706e-4119-90a0-5c5d2d815031` | TRANSFER | 1000 | FAILED | OTP_ATTEMPTS_EXCEEDED |
| poc04 | BUGHUNTER_TRANSFER_04E | `721b9a5a-ce0f-4105-b5b3-b839dae9238b` | TRANSFER | 1000 | CANCELLED | CANCELLED_BY_USER |
| poc04 | BUGHUNTER_TRANSFER_04F | `3f5ddc09-b88c-4b21-9fc8-dc3df2629921` | TRANSFER | 1000 | CANCELLED | CANCELLED_BY_USER |
| poc06 | BUGHUNTER_DEPOSIT_060 | `88f64f54-c74a-4bec-ad1a-d6d69ae79493` | DEPOSIT | 45000000 | COMPLETED |  |
| poc06 | BUGHUNTER_TRANSFER_06A0 | `1d798d16-3cbb-4d78-8ea6-6aaff24cd599` | TRANSFER | 1000 | CANCELLED | CANCELLED_BY_USER |
| poc06 | BUGHUNTER_TRANSFER_06A1 | `71a2451b-4143-4e3a-8be4-7b3664f23658` | TRANSFER | 1000 | CANCELLED | CANCELLED_BY_USER |
| poc06 | BUGHUNTER_TRANSFER_06A2 | `890d1083-54ac-4a5c-bf1c-807c8d27a0b7` | TRANSFER | 1000 | CANCELLED | CANCELLED_BY_USER |
| poc06 | BUGHUNTER_TRANSFER_06A3 | `d9596ba0-9d30-427d-8ef3-fdda23ef808c` | TRANSFER | 1000 | CANCELLED | CANCELLED_BY_USER |
| poc06 | BUGHUNTER_TRANSFER_06A4 | `63a9cf43-7d31-4efa-899b-afb3315335b5` | TRANSFER | 1000 | CANCELLED | CANCELLED_BY_USER |
| poc06 | BUGHUNTER_TRANSFER_06B0 | `6e54948c-6dc0-4147-b06d-0b0580d3c3f2` | TRANSFER | 20000000 | CANCELLED | CANCELLED_BY_USER |
| poc06 | BUGHUNTER_TRANSFER_06B1 | `71318526-1f26-48f0-9cbe-98cdaa614f2b` | TRANSFER | 20000000 | COMPLETED |  |
| poc07 | BUGHUNTER_DEPOSIT_070 | `8c0ad283-ea35-404c-afe6-6d6191d6d80f` | DEPOSIT | 100000 | COMPLETED |  |
| poc07 | BUGHUNTER_TRANSFER_070 | `a2eabb1a-5666-4d6d-98b3-2b1e98b7599d` | TRANSFER | 1000 | CANCELLED | CANCELLED_BY_USER |
| poc09 | BUGHUNTER_DEPOSIT_090 | `3db7ce8b-550a-4d7a-aef2-3d49519cc946` | DEPOSIT | 3000000 | COMPLETED |  |
| poc09 | BUGHUNTER_TRANSFER_09C | `9b981307-568b-40ba-9f78-30ef51f4b4ff` | TRANSFER | 2850000 | COMPLETED |  |
| poc09 | BUGHUNTER_DEPOSIT_091 | `5a82620e-85e9-435b-bf10-28e683791293` | DEPOSIT | 3000000 | COMPLETED |  |
| poc09 | BUGHUNTER_TRANSFER_09A | `1698a3a9-6c3c-43e8-bb59-af9d99e9b3c0` | TRANSFER | 10000 | COMPLETED |  |
| poc09 | BUGHUNTER_TRANSFER_09B | `4a5b7bba-ffc6-48b9-8486-f1abce56cb7d` | TRANSFER | 2983000 | COMPLETED |  |
| poc09 | BUGHUNTER_DEPOSIT_09C | `586ed20c-2201-4a44-86eb-c3a3941f4c5f` | DEPOSIT | 500000 | COMPLETED |  |
| poc11 | BUGHUNTER_DEPOSIT_110 | `f80d1f1b-0a42-44e2-a758-150ee2a6ef5d` | DEPOSIT | 50000 | COMPLETED |  |
| poc11 | BUGHUNTER_TRANSFER_110 | `7ccc3e2e-a6b4-4db2-ba32-3f5a92a09a89` | TRANSFER | 1000 | COMPLETED |  |

## Posting ledger không có giao dịch Payment (PoC08 — BH-02)

| transaction_id (ledger) | wallet_id | Số tiền |
|---|---|---|
| `cc7bddc9-08bc-4307-8b25-a189bac738d5` | `02ca1c6f-beab-46a0-9e74-3315c8588690` | 1 |

Tổng hợp trạng thái giao dịch BUGHUNTER: {'COMPLETED': 36, 'FAILED': 11, 'PENDING_OTP': 2, 'CANCELLED': 11}. Giao dịch `PENDING_OTP` còn lại sẽ được reconciler chuyển `EXPIRED` sau 15 phút.
