      ******************************************************************
      * WIRESETL  WIRECHECK NIGHTLY SETTLEMENT FILE
      *
      * RECORDS ARE 350 BYTES, US-ASCII, EACH FOLLOWED BY A LINE FEED.
      * ORDER: ONE HEADER, ONE DETAIL PER SETTLED WIRE, ONE TRAILER.
      * NUMERIC FIELDS ARE RIGHT ALIGNED AND ZERO PADDED.
      * AMOUNTS ARE IN CENTS. V MARKS THE IMPLIED DECIMAL POINT.
      * TEXT FIELDS ARE LEFT ALIGNED AND SPACE PADDED.
      * DATES ARE YYYYMMDD. TIMESTAMPS ARE YYYYMMDDHHMMSS IN UTC.
      ******************************************************************
       01  WIRESETL-HEADER.
           05  HDR-RECORD-TYPE           PIC X(01).
               88  HDR-RECORD            VALUE 'H'.
           05  HDR-FILE-ID               PIC X(08).
           05  HDR-BUSINESS-DATE         PIC 9(08).
           05  HDR-CREATED-AT            PIC 9(14).
           05  FILLER                    PIC X(319).
      *
       01  WIRESETL-DETAIL.
           05  DTL-RECORD-TYPE           PIC X(01).
               88  DTL-RECORD            VALUE 'D'.
           05  DTL-SEQUENCE              PIC 9(07).
           05  DTL-MESSAGE-ID            PIC X(35).
           05  DTL-END-TO-END-ID         PIC X(35).
           05  DTL-DEBTOR-INSTITUTION    PIC X(03).
           05  DTL-DEBTOR-TRANSIT        PIC X(05).
           05  DTL-DEBTOR-ACCOUNT        PIC X(34).
           05  DTL-CREDITOR-NAME         PIC X(140).
      *    INSTITUTION AND TRANSIT, OR A BIC FOR INTERNATIONAL WIRES.
           05  DTL-CREDITOR-ROUTING      PIC X(11).
           05  DTL-CREDITOR-ACCOUNT      PIC X(34).
           05  DTL-CURRENCY              PIC X(03).
           05  DTL-AMOUNT                PIC 9(11)V99.
           05  DTL-VALUE-DATE            PIC 9(08).
           05  DTL-SETTLED-AT            PIC 9(14).
           05  FILLER                    PIC X(07).
      *
       01  WIRESETL-TRAILER.
           05  TRL-RECORD-TYPE           PIC X(01).
               88  TRL-RECORD            VALUE 'T'.
      *    NUMBER OF DETAIL RECORDS.
           05  TRL-RECORD-COUNT          PIC 9(07).
      *    SUM OF DTL-AMOUNT ACROSS ALL CURRENCIES. A CONTROL TOTAL ONLY.
           05  TRL-HASH-TOTAL            PIC 9(13)V99.
           05  FILLER                    PIC X(327).
